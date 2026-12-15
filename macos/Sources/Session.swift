import Foundation

#if os(macOS)
  import CommonCrypto
  import Security
#else
  @_silgen_name("testHMAC") private func testHMAC(
    _ k: UnsafePointer<UInt8>, _ n: Int, _ m: UnsafePointer<UInt8>, _ l: Int,
    _ o: UnsafeMutablePointer<UInt8>)
  @_silgen_name("testAES") private func testAES(
    _ k: UnsafePointer<UInt8>, _ m: UnsafePointer<UInt8>, _ o: UnsafeMutablePointer<UInt8>
  ) -> Int32
#endif

typealias Bytes = [UInt8]
func word(_ n: Int) -> Bytes { [UInt8(truncatingIfNeeded: n), UInt8(truncatingIfNeeded: n >> 8)] }
func u16(_ b: Bytes, _ i: Int = 0) -> Int { Int(b[i]) + Int(b[i + 1]) * 256 }
func hexToken(_ text: String) -> Bytes? {
  let chars = Array(text.trimmingCharacters(in: .whitespacesAndNewlines).utf8)
  guard chars.count == 24,
    chars.allSatisfy({ (48...57).contains($0) || (65...70).contains($0) || (97...102).contains($0) }
    )
  else { return nil }
  return stride(from: 0, to: 24, by: 2).map {
    UInt8(String(decoding: chars[$0...$0 + 1], as: UTF8.self), radix: 16)!
  }
}
func equalMAC(_ a: Bytes, _ b: Bytes) -> Bool {
  guard a.count == b.count else { return false }
  var diff: UInt8 = 0
  for i in a.indices { diff |= a[i] ^ b[i] }
  return diff == 0
}
func mac256(_ key: Bytes, _ msg: Bytes) -> Bytes {
  var result = Bytes(repeating: 0, count: 32)
  #if os(macOS)
    CCHmac(CCHmacAlgorithm(kCCHmacAlgSHA256), key, key.count, msg, msg.count, &result)
  #else
    testHMAC(key, key.count, msg, msg.count, &result)
  #endif
  return result
}
enum SessionError: Error { case invalid, crypto, verification, exhausted, shortPacket, duplicate, older, envelope }
struct SessionKeys {
  let device, app, deviceIV, appIV, deviceProof, appProof: Bytes
  init(token: Bytes, local: Bytes, remote: Bytes) throws {
    guard token.count == 12, local.count == 16, remote.count == 16, local != remote else {
      throw SessionError.invalid
    }
    let salt = local + remote
    let prk = mac256(salt, token)
    let info = Bytes("mible-login-info".utf8)
    let first = mac256(prk, info + [1])
    let second = mac256(prk, first + info + [2])
    device = Bytes(first.prefix(16))
    app = Bytes(first.suffix(16))
    deviceIV = Bytes(second[0..<4])
    appIV = Bytes(second[4..<8])
    deviceProof = mac256(device, remote + local)
    appProof = mac256(app, salt)
  }
}
// Xiaomi uses CCM with a 96-bit nonce, 32-bit authenticator and no associated data.
struct PacketCipher {
  let key, nonce: Bytes
  init(_ key: Bytes, _ iv: Bytes, _ counter: Int) throws {
    guard key.count == 16, iv.count == 4, (0...65535).contains(counter) else {
      throw SessionError.exhausted
    }
    self.key = key
    nonce = iv + [0, 0, 0, 0] + word(counter) + [0, 0]
  }
  private func block(_ input: Bytes) throws -> Bytes {
    guard input.count == 16 else { throw SessionError.invalid }
    var out = Bytes(repeating: 0, count: 16)
    #if os(macOS)
      var written = 0
      let code = CCCrypt(
        CCOperation(kCCEncrypt), CCAlgorithm(kCCAlgorithmAES), CCOptions(kCCOptionECBMode), key, 16,
        nil, input, 16, &out, 16, &written)
      guard code == 0 && written == 16 else { throw SessionError.crypto }
    #else
      guard testAES(key, input, &out) == 1 else { throw SessionError.crypto }
    #endif
    return out
  }
  private func size(_ n: Int) -> Bytes { [0, UInt8(n >> 8), UInt8(truncatingIfNeeded: n)] }
  private func transform(_ input: Bytes) throws -> Bytes {
    guard input.count <= 4095 else { throw SessionError.invalid }
    var output = input
    for i in stride(from: 0, to: input.count, by: 16) {
      let pad = try block([2] + nonce + size(1 + i / 16))
      for j in 0..<min(16, input.count - i) { output[i + j] ^= pad[j] }
    }
    return output
  }
  private func tag(_ plain: Bytes) throws -> Bytes {
    var state = try block([10] + nonce + size(plain.count))
    for i in stride(from: 0, to: plain.count, by: 16) {
      for j in 0..<min(16, plain.count - i) { state[j] ^= plain[i + j] }
      state = try block(state)
    }
    let mask = try block([2] + nonce + [0, 0, 0])
    return (0..<4).map { state[$0] ^ mask[$0] }
  }
  func seal(_ plain: Bytes) throws -> Bytes { try transform(plain) + tag(plain) }
  func open(_ data: Bytes) throws -> Bytes {
    guard data.count >= 4 else { throw SessionError.invalid }
    let plain = try transform(Bytes(data.dropLast(4)))
    guard try equalMAC(tag(plain), Bytes(data.suffix(4))) else { throw SessionError.verification }
    return plain
  }
}

struct Channel {
  var outgoing = [Bytes]()
  var count = 0, next = 1
  var incoming = Bytes()
  var kind: UInt8 = 0
  mutating func begin(_ code: UInt8, _ bytes: Bytes) throws -> Bytes {
    guard outgoing.isEmpty, !bytes.isEmpty, bytes.count <= 4101 else { throw SessionError.invalid }
    for i in stride(from: 0, to: bytes.count, by: 18) {
      outgoing.append(word(1 + i / 18) + bytes[i..<min(i + 18, bytes.count)])
    }
    return [0, 0, 0, code] + word(outgoing.count)
  }
  mutating func receive(_ b: Bytes) throws -> (writes: [Bytes], message: Bytes?) {
    guard b.count >= 3 else { throw SessionError.invalid }
    let seq = u16(b)
    if seq == 0 {
      guard b.count >= 4 else { throw SessionError.invalid }
      switch b[2] {
      case 0:
        guard b.count == 6, count == 0, (1...228).contains(u16(b, 4)) else {
          throw SessionError.invalid
        }
        kind = b[3]
        count = u16(b, 4)
        next = 1
        incoming = []
        return ([[0, 0, 1, 1]], nil)
      case 1:
        switch b[3] {
        case 0:
          outgoing.removeAll()
          return ([], nil)
        case 1:
          guard !outgoing.isEmpty else { throw SessionError.invalid }
          return (outgoing, nil)
        default: throw SessionError.invalid
        }
      case 2:
        guard count == 0 else { throw SessionError.invalid }
        kind = b[3]
        return ([[0, 0, 3, 0]], Bytes(b.dropFirst(4)))
      default: throw SessionError.invalid
      }
    }
    guard seq == next, seq <= count, incoming.count + b.count - 2 <= 4101 else {
      throw SessionError.invalid
    }
    incoming += b.dropFirst(2)
    next += 1
    if seq == count {
      count = 0
      return ([[0, 0, 1, 0]], incoming)
    }
    return ([], nil)
  }
}

struct Login {
  enum Phase { case nonce, proof, approval, active }
  var phase = Phase.nonce
  private(set) var keys: SessionKeys?
  let nonce: Bytes
  private var token: Bytes
  var channel = Channel()
  init(_ token: Bytes, nonce: Bytes = (0..<16).map { _ in UInt8.random(in: 0...255) }) {
    self.token = token
    self.nonce = nonce
  }
  mutating func begin() throws -> Bytes { try channel.begin(11, nonce) }
  mutating func process(_ b: Bytes) throws -> [Bytes] {
    var (writes, message) = try channel.receive(b)
    guard let payload = message else { return writes }
    switch (phase, channel.kind) {
    case (.nonce, 13):
      keys = try SessionKeys(token: token, local: nonce, remote: payload)
      token = []
      phase = .proof
    case (.proof, 12):
      guard let keys, equalMAC(keys.deviceProof, payload) else { throw SessionError.verification }
      writes.append(try channel.begin(10, keys.appProof))
      phase = .approval
    default: throw SessionError.invalid
    }
    return writes
  }
  mutating func accept(_ b: Bytes) throws {
    guard phase == .approval, b == [0x21, 0, 0, 0], keys != nil else {
      throw SessionError.verification
    }
    phase = .active
  }
}

struct SecureLink {
  let keys: SessionKeys
  private var sent = 0, received = -1
  private var seen: UInt64 = 0
  private(set) var reordered = false
  init(_ keys: SessionKeys) { self.keys = keys }
  mutating func send(_ packet: Bytes) throws -> Bytes {
    let cipher = try PacketCipher(keys.app, keys.appIV, sent)
    let result = try word(sent) + cipher.seal(packet)
    sent += 1
    return result
  }
  mutating func read(_ bytes: Bytes) throws -> SpecFrame {
    guard bytes.count >= 11 else { throw SessionError.shortPacket }
    let n = u16(bytes)
    let age = received - n
    guard age < 64 else { throw SessionError.older }
    if age >= 0 && (seen & (UInt64(1) << age)) != 0 { throw SessionError.duplicate }
    let plain = try PacketCipher(keys.device, keys.deviceIV, n).open(Bytes(bytes.dropFirst(2)))
    guard let frame = SpecFrame(plain) else { throw SessionError.envelope }
    // Advance only after both the authentication tag and envelope have passed.
    reordered = age > 0
    if age < 0 {
      seen = (seen << (-age)) | 1
      received = n
    } else {
      seen |= UInt64(1) << age
    }
    return frame
  }
}
enum Vault {
  #if os(macOS)
    static func query(_ id: UUID) -> [String: Any] {
      [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "local.current.CableMonitor.standard",
        kSecAttrAccount as String: id.uuidString,
      ]
    }
    static func load(_ id: UUID) -> Bytes? {
      var q = query(id)
      q[kSecReturnData as String] = true
      var result: CFTypeRef?
      guard SecItemCopyMatching(q as CFDictionary, &result) == errSecSuccess,
        let data = result as? Data, data.count == 12
      else { return nil }
      return Bytes(data)
    }
    static func save(_ bytes: Bytes, _ id: UUID) -> Bool {
      var q = query(id)
      let values = [kSecValueData as String: Data(bytes)]
      if SecItemUpdate(q as CFDictionary, values as CFDictionary) == errSecSuccess { return true }
      q[kSecValueData as String] = Data(bytes)
      return SecItemAdd(q as CFDictionary, nil) == errSecSuccess
    }
    static func forget(_ id: UUID) -> Bool {
      let code = SecItemDelete(query(id) as CFDictionary)
      return code == errSecSuccess || code == errSecItemNotFound
    }
  #else
    static func save(_ b: Bytes, _ id: UUID) -> Bool { false }
    static func load(_ id: UUID) -> Bytes? { nil }
    static func forget(_ id: UUID) -> Bool { false }
  #endif
}

// One user-selected text file containing only the cable's Standard BLE token.
func singleToken(_ data: Data) -> String? {
  guard data.count <= 64, let text = String(data: data, encoding: .utf8),
        hexToken(text) != nil else { return nil }
  return text.trimmingCharacters(in: .whitespacesAndNewlines)
}
