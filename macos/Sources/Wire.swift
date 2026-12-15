import Foundation

#if os(macOS)
  import CommonCrypto
#else
  @_silgen_name("SHA256") private func hash256(
    _ ptr: UnsafeRawPointer?, _ count: Int, _ result: UnsafeMutablePointer<UInt8>
  ) -> UnsafeMutablePointer<UInt8>?
#endif

struct SyncFailure: LocalizedError {
  let message: String
  var errorDescription: String? { message }
  init(_ text: String) { message = text }
}
func checkedSync(
  _ ok: Bool, _ message: String = "Recording verification failed. Check the files on the NAS."
) throws {
  if !ok { throw SyncFailure(message) }
}
extension Data {
  var fingerprint: String {
    var result = [UInt8](repeating: 0, count: 32)
    withUnsafeBytes { (raw: UnsafeRawBufferPointer) in
      #if os(macOS)
        _ = CC_SHA256(raw.baseAddress, CC_LONG(count), &result)
      #else
        _ = hash256(raw.baseAddress, count, &result)
      #endif
    }
    return result.map { String(format: "%02x", $0) }.joined()
  }
}

// Android DataOutputStream, big endian. USB identifiers are ASCII, a subset of modified UTF-8.
enum Wire {
  static let limit = 16 * 1024 * 1024
  static func encode(_ s: Session) throws -> Data {
    var data = Data()
    func put<T: FixedWidthInteger>(_ n: T) {
      withUnsafeBytes(of: n.bigEndian) { data.append(contentsOf: $0) }
    }
    func flag(_ b: Bool) { put(UInt8(b ? 1 : 0)) }
    func millis(_ seconds: Double) throws -> Int64 {
      guard let n = Int64(exactly: (seconds * 1000).rounded()) else {
        throw SyncFailure("Invalid recording timestamp.")
      }
      return n
    }
    let merged = s.merged == true
    let version = (merged ? 3 : 2) + (s.trimmedCopy == true ? 2 : 0)
    put(Int32(version))
    flag(s.isLive != true)
    put(Int32(s.samples.count))
    var tick: Int64 = 0
    var previous: Sample?
    for row in s.samples {
      let time = try millis(row.time.timeIntervalSince1970)
      let elapsed = try millis(row.elapsed ?? row.time.timeIntervalSince1970)
      if let last = previous {
        tick = max(
          elapsed, tick + (row.interrupted == true && row.interval(after: last) == 0 ? 0 : 1))
      } else {
        tick = elapsed
      }
      previous = row
      put(time)
      put(tick)
      flag(row.input != nil)
      for p in [row.one, row.two, row.input].compactMap({ $0 }) {
        put(p.volts.bitPattern)
        put(p.amps.bitPattern)
        put((p.factor ?? 1).bitPattern)
      }
      for id in [row.device1, row.device2] {
        let code = Accessory(raw: id ?? "").code
        try checkedSync(code.utf8.count <= 9)
        put(UInt16(code.utf8.count))
        data.append(contentsOf: code.utf8)
      }
      put(UInt8(clamping: row.battery1 ?? 255))
      put(UInt8(clamping: row.battery2 ?? 255))
      flag(row.interrupted == true)
    }
    put(Int32(s.signals.count))
    for point in s.signals {
      put(try millis(point.time.timeIntervalSince1970))
      put(Int32(point.dbm))
      if merged { flag(point.interrupted == true) }
    }
    _ = try decode(data, id: s.id)
    return data
  }

  static func decode(_ data: Data, id: UUID) throws -> Session {
    try checkedSync(data.count <= limit)
    var i = 0
    func read<T: FixedWidthInteger>(_ type: T.Type) throws -> T {
      let n = MemoryLayout<T>.size
      try checkedSync(i + n <= data.count)
      defer { i += n }
      return data.withUnsafeBytes { T(bigEndian: $0.loadUnaligned(fromByteOffset: i, as: T.self)) }
    }
    func flag() throws -> Bool {
      let v = try read(UInt8.self)
      try checkedSync(v < 2)
      return v == 1
    }
    func time() throws -> Double {
      let n = try read(Int64.self)
      try checkedSync((-62_135_596_800_000...253_402_300_799_999).contains(n))
      return Double(n) / 1000
    }
    func port() throws -> Port {
      let v = Double(bitPattern: try read(UInt64.self))
      let a = Double(bitPattern: try read(UInt64.self))
      let f = Double(bitPattern: try read(UInt64.self))
      try checkedSync(
        (0...60).contains(v) && (0...10).contains(a) && v * a <= 260 && (0.8...1.2).contains(f))
      return Port(volts: v, amps: a, factor: f)
    }
    func device() throws -> String? {
      let n = Int(try read(UInt16.self))
      if n == 0 { return nil }
      try checkedSync(n == 9 && i + n <= data.count)
      let code = String(decoding: data[i..<i + n], as: UTF8.self)
      try checkedSync(
        code.range(of: "^[0-9A-Fa-f]{4}:[0-9A-Fa-f]{4}$", options: .regularExpression) != nil)
      i += n
      let label =
        ["05AC": "Apple", "18D1": "Google", "04E8": "Samsung", "045E": "Microsoft"][
          String(code.prefix(4))] ?? "USB"
      return label + " " + code
    }
    let v = try read(Int32.self)
    try checkedSync((1...5).contains(v))
    var s = Session()
    s.id = id
    s.isLive = try !flag()
    s.merged = v == 3 || v == 5
    s.trimmedCopy = v >= 4
    func count() throws -> Int {
      let n = Int(try read(Int32.self))
      try checkedSync(
        (0...(s.merged == true ? 100000 : 3600)).contains(n), "Unsupported recording size.")
      return n
    }
    func battery() throws -> Int? {
      if v == 1 { return nil }
      let n = Int(try read(UInt8.self))
      return n <= 100 ? n : nil
    }
    let n = try count()
    for _ in 0..<n {
      let date = Date(timeIntervalSince1970: try time())
      let tick = try time()
      let input = try flag()
      let row = try Sample(
        time: date, one: port(), two: port(), input: input ? port() : nil, elapsed: tick,
        device1: device(), device2: device(), battery1: battery(), battery2: battery(),
        interrupted: v >= 2 ? flag() : false)
      s.add(row)
    }
    let signals = try count()
    for _ in 0..<signals {
      let date = Date(timeIntervalSince1970: try time())
      let dbm = Int(try read(Int32.self))
      try checkedSync((-255...127).contains(dbm))
      s.signals.append(
        try SignalSample(time: date, dbm: dbm, interrupted: s.merged == true ? flag() : false))
    }
    try checkedSync(i == data.count && n == s.samples.count && n + signals > 0)
    return s
  }
}
