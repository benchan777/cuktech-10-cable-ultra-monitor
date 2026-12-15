import Foundation

struct Beacon: Equatable {
  let product, version, mode: Int
  let registered: Bool
  init?(_ bytes: Data) {
    let b = Array(bytes)
    guard b.count >= 5 else { return nil }
    if b[0] & 16 != 0 && b.count < 11 { return nil }
    product = Int(b[2]) | Int(b[3]) << 8
    version = Int(b[1] >> 4)
    mode = Int((b[1] >> 2) & 3)
    registered = b[1] & 1 != 0
  }
  var matches: Bool { product == 30415 }
  var auth: String { ["RC4", "Secure", "Standard", "PSK"][mode] }
}

func firmwareText(_ data: Data) -> String? {
  let bytes = data.prefix { $0 != 0 }
  guard !bytes.isEmpty, bytes.allSatisfy({ (32...126).contains($0) }) else { return nil }
  return String(bytes: bytes, encoding: .ascii)
}

struct Property: Hashable {
  let service, id: Int
  init(_ s: Int, _ p: Int) {
    service = s
    id = p
  }
  static let display = Property(2, 1), brightness = Property(2, 2), interval = Property(2, 3)
  static let lock = Property(2, 13), page = Property(2, 14)
  static let safe1 = Property(3, 6), safe2 = Property(4, 6)
  static let ufcs1 = Property(3, 7), ufcs2 = Property(4, 7), scp2 = Property(4, 8)
  static let readable =
    [1, 2, 3, 4, 5, 6, 9, 10, 12, 13, 14, 15].map { Property(2, $0) }
    + [3, 4].flatMap { s in [6, 7, 8].map { Property(s, $0) } }
}

// The inner envelope only. Never transmit these bytes directly over GATT.
struct SpecFrame {
  let version, transaction, opcode: Int
  let body: [UInt8]
  init?(_ b: [UInt8]) {
    guard b.count >= 5 else { return nil }
    version = Int(b[1] >> 4)
    guard (1...2).contains(version), Int(b[0]) + Int(b[1] & 15) * 256 == b.count else { return nil }
    transaction = Int(b[2]) + Int(b[3]) * 256
    opcode = Int(b[4])
    body = Array(b.dropFirst(5))
  }
  struct Result {
    let key: Property
    let status: Int
    let type: Int?
    let bytes: [UInt8]
    var string: String? { type == 10 ? String(bytes: bytes, encoding: .utf8) : nil }
  }
  func properties() -> [Result]? {
    guard opcode == 3, let count = body.first else { return nil }
    var index = 1
    func number(_ width: Int) -> Int? {
      guard index + width <= body.count else { return nil }
      defer { index += width }
      return Int(body[index]) + (width == 2 ? Int(body[index + 1]) * 256 : 0)
    }
    var values = [Result]()
    for _ in 0..<Int(count) {
      guard let s = number(1), let p = number(version), let status = number(2) else { return nil }
      var type: Int?
      var bytes = [UInt8]()
      if status == 0 {
        guard let field = number(2) else { return nil }
        type = field >> 12
        let end = index + (field & 4095)
        guard end <= body.count else { return nil }
        bytes = Array(body[index..<end])
        index = end
      }
      values.append(Result(key: Property(s, p), status: status, type: type, bytes: bytes))
    }
    return index == body.count ? values : nil
  }
}

struct Controls: Codable, Equatable {
  var display = true, brightness = 100, interval = 5, lock = false, page = 0
  var safe1 = false, safe2 = false, ufcs1 = false, ufcs2 = false, scp2 = false
  var properties: [Property: Int] {
    [
      .display: display ? 1 : 0, .brightness: brightness, .interval: interval,
      .lock: lock ? 1 : 0, .page: page, .safe1: safe1 ? 1 : 0, .safe2: safe2 ? 1 : 0,
      .ufcs1: ufcs1 ? 1 : 0, .ufcs2: ufcs2 ? 1 : 0, .scp2: scp2 ? 1 : 0,
    ]
  }
}

struct Port: Codable {
  let volts, amps: Double
  var watts: Double { volts * amps }
}
struct Sample: Codable, Identifiable {
  let time: Date
  let one, two: Port
  var id: Date { time }
  var total: Double { one.watts + two.watts }
  static func example(_ time: Date, _ tick: Int) -> Sample {
    let t = Double(tick)
    let a = 2.6 + 0.29 * sin(t / 8) + 0.09 * cos(t / 2) + (tick % 56 < 26 ? 0.55 : 0)
    let b = 1.9 + 0.25 * cos(t / 5) + (tick % 42 < 22 ? 0.65 : 0)
    return Sample(time: time, one: Port(volts: 20, amps: a), two: Port(volts: 9, amps: b))
  }
}
struct Session: Codable, Identifiable {
  var id = UUID()
  var samples: [Sample] = []
  var wattHours = 0.0
  mutating func add(_ s: Sample) {
    if let last = samples.last {
      let dt = s.time.timeIntervalSince(last.time)
      guard dt > 0 else { return }
      if dt <= 5 { wattHours += (s.total + last.total) * dt / 7200 }
    }
    samples.append(s)
  }
  var csv: String {
    let fmt = ISO8601DateFormatter()
    fmt.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    return "source,utc,out1_V,out1_A,out1_W,out2_V,out2_A,out2_W,total_W\n"
      + samples.map { s in
        let numbers = [
          s.one.volts, s.one.amps, s.one.watts, s.two.volts, s.two.amps, s.two.watts, s.total,
        ]
        return "demo," + fmt.string(from: s.time) + ","
          + numbers.map { String($0) }.joined(separator: ",") + "\n"
      }.joined()
  }
}
