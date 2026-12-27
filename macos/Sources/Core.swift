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
    guard (opcode == 3 || opcode == 4), let count = body.first, count > 0 else { return nil }
    var index = 1
    func number(_ width: Int) -> Int? {
      guard index + width <= body.count else { return nil }
      defer { index += width }
      return Int(body[index]) + (width == 2 ? Int(body[index + 1]) * 256 : 0)
    }
    var values = [Result]()
    for _ in 0..<Int(count) {
      guard let s = number(1), let p = number(version), let status = (opcode == 4 ? 0 : number(2)) else { return nil }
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

struct Port: Codable, Equatable {
  let volts, amps: Double
  // Historical samples may contain a multiplier. Live readings leave it unset.
  var factor: Double? = nil
  var watts: Double { volts * amps * (factor ?? 1) }
}
struct Sample: Codable, Identifiable {
  let time: Date
  let one, two: Port
  var input: Port? = nil
  var elapsed: Double? = nil
  var device1: String? = nil
  var device2: String? = nil
  var accumulated1: Double? = nil
  var accumulated2: Double? = nil
  var battery1: Int? = nil
  var battery2: Int? = nil
  var interrupted: Bool? = nil
  var id: Date { time }
  func interval(after old: Sample) -> Double {
    if let current = elapsed, let prior = old.elapsed { return current - prior }
    return time.timeIntervalSince(old.time)
  }
  var total: Double { one.watts + two.watts }
  static func example(_ time: Date, _ tick: Int) -> Sample {
    let t = Double(tick)
    let a = 2.6 + 0.29 * sin(t / 8) + 0.09 * cos(t / 2) + (tick % 56 < 26 ? 0.55 : 0)
    let b = 1.9 + 0.25 * cos(t / 5) + (tick % 42 < 22 ? 0.65 : 0)
    return Sample(time: time, one: Port(volts: 20, amps: a), two: Port(volts: 9, amps: b))
  }
}
// Chunking keeps snapshots cheap: a shared live window copies one page on update.
struct SampleBuffer<Element:Codable>: RandomAccessCollection, Encodable {
  // Downsample only the evicted prefix. Each retained point carries any gap
  // since the previous one, independently of the current sampling stride.
  private var earlier:[(Element,Bool)] = []
  private var stride = 1, skip = 0, broken = false
  private let gap: ((Element,Element)->Bool)?
  var origin:Element? { earlier.first?.0 ?? first }
  var prefixCount:Int { earlier.count }
  func overview(mark:(Element)->Element) -> [Element] {
    var result = earlier.map { $0.1 ? mark($0.0) : $0.0 }
    for (i,v) in enumerated() { result.append(i == 0 && broken ? mark(v) : v) }
    return result
  }
  private mutating func retain(_ value:Element, next:Element) {
    guard let gap else { return }
    if skip == 0 {
      earlier.append((value,broken))
      broken = false
      if earlier.count == 2048 {
        for i in 1..<1024 {
          let item = earlier[2*i]
          earlier[i] = (item.0,item.1 || earlier[2*i-1].1)
        }
        broken = earlier[2047].1
        earlier.removeLast(1024)
        skip = stride
        stride *= 2
      } else { skip = stride }
    }
    skip -= 1
    broken = broken || gap(value,next)
  }
  private let timestamp: ((Element) -> Date)?
  private var ordered = true

  func window(from:Date, through end:Date, time:(Element)->Date) -> [Element] {
    guard ordered, let timestamp else { return filter { time($0) >= from && time($0) <= end } }
    var lo = 0, hi = count
    while lo < hi {
      let mid = (lo + hi) / 2
      if timestamp(self[mid]) < from { lo = mid + 1 } else { hi = mid }
    }
    var result = [Element]()
    result.reserveCapacity(count-lo)
    for i in lo..<count {
      let element = self[i]
      if timestamp(element) > end { break }
      result.append(element)
    }
    return result
  }

  private var pages:[[Element]] = []
  private var head = 0
  private let limit:Int?
  private(set) var count = 0
  var startIndex:Int { 0 }
  var endIndex:Int { count }
  init(limit:Int? = nil, timestamp:((Element)->Date)? = nil, gap:((Element,Element)->Bool)? = nil) {
    self.limit = limit
    self.timestamp = timestamp
    self.gap = gap
  }

  subscript(i:Int) -> Element {
    precondition(indices.contains(i))
    let slot = (head+i) % (limit ?? Int.max)
    return pages[slot/64][slot%64]
  }
  mutating func append(_ value:Element) {
    if ordered, let timestamp, let last, timestamp(last) > timestamp(value) { ordered = false }
    if let limit, count == limit {
      if count > 1 { retain(self[0],next:self[1]) }
      pages[head/64][head%64] = value
      head = (head+1)%limit
    } else {
      let slot = (head+count) % (limit ?? Int.max)
      if slot/64 == pages.count { pages.append([]) }
      if slot%64 < pages[slot/64].count { pages[slot/64][slot%64] = value }
      else { pages[slot/64].append(value) }
      count += 1
    }
  }
  mutating func append<S:Sequence>(contentsOf values:S) where S.Element == Element {
    for value in values { append(value) }
  }
  mutating func removeFirst() {
    precondition(count>0)
    head = (head+1) % (limit ?? Int.max)
    count -= 1
  }
  func encode(to encoder:Encoder) throws {
    var list = encoder.unkeyedContainer()
    for value in self { try list.encode(value) }
  }
}

// Accumulate the synchronized outputs at the same acceptance boundary as Wh.
struct RecordingPower {
  private var high = -Double.infinity
  private var low = Double.infinity
  mutating func accept(_ watts: Double) {
    guard watts.isFinite else { return }
    high = max(high, watts)
    low = min(low, watts)
  }
  var title: String {
    guard high.isFinite else { return "Cuktech session" }
    let magnitude = max(abs(high), abs(low))
    guard magnitude > 0 else { return "Idle session" }
    let digits = magnitude < 10 ? 2 : 0
    // Start with the shortest decimal representation, like BigDecimal.valueOf on Android.
    let locale = Locale(identifier:"en_US_POSIX")
    guard var decimal = Decimal(string:String(magnitude), locale:locale) else { return "Cuktech session" }
    var rounded = Decimal()
    NSDecimalRound(&rounded, &decimal, digits, .plain)
    var value = NSDecimalString(&rounded, locale)
    if digits == 2 {
      if !value.contains(".") { value += "." }
      if let point = value.firstIndex(of:".") {
        value += String(repeating:"0", count:max(0,3 - value.distance(from:point,to:value.endIndex)))
      }
    }
    return value + (high > 0 ? " W charging session" : " W session")
  }
}

struct Session: Codable, Identifiable {
  var id = UUID()
  var samples: SampleBuffer<Sample>
  var signals: SampleBuffer<SignalSample>
  var isLive: Bool?
  var merged: Bool?
  var trimmedCopy: Bool?
  var oneWh: Double = 0
  var twoWh: Double = 0
  var wattHours: Double { oneWh + twoWh }
  init(window:Bool = false) {
    samples = SampleBuffer(limit:window ? 3600 : nil, timestamp:{ $0.time }) { a,b in
      b.interrupted == true || b.interval(after:a) > 5 || b.time.timeIntervalSince(a.time) > 5 || b.time <= a.time
    }
    signals = SampleBuffer(limit:window ? 3600 : nil, timestamp:{ $0.time }) { a,b in
      b.interrupted == true || b.time.timeIntervalSince(a.time) > 10 || b.time <= a.time
    }
  }
  var sampleCount = 0, intervals = 0
  var duration = 0.0, covered = 0.0, paired = 0.0
  var inputWh = 0.0, pairedOutput = 0.0, estimatedWh = 0.0
  var minInterval = Double.infinity, maxInterval = 0.0
  var gaps = 0, shortGaps = 0, skipped = 0.0
  // Product labels are used only for session titles.
  var productLabels = Set<String>()
  private(set) var titlePower = RecordingPower()
  var coverage: Double? { duration > 0 ? 100 * covered / duration : nil }
  var loss: Double? { paired > 0 ? inputWh - pairedOutput : nil }
  var efficiency: Double? { inputWh > 0 ? 100 * pairedOutput / inputWh : nil }
  // Don't show a ratio against an input that displays as 0.000 Wh.
  var displayEfficiency: Double? { inputWh >= 0.0005 ? efficiency : nil }
  var stats: String {
    guard intervals > 0 else { return "Waiting for two readings" }
    return String(format:"%d samples  ·  Avg %.3f s  ·  Min %.3f s  ·  Max %.3f s",sampleCount,duration/Double(intervals),minInterval,maxInterval)
  }
  enum CodingKeys: CodingKey { case samples, id, isLive, signals, merged, trimmedCopy }
  init(from decoder: Decoder) throws {
    self.init()
    let c = try decoder.container(keyedBy: CodingKeys.self)
    id = try c.decode(UUID.self, forKey: .id)
    signals.append(contentsOf:try c.decodeIfPresent([SignalSample].self,forKey:.signals) ?? [])
    merged = try c.decodeIfPresent(Bool.self,forKey:.merged)
    trimmedCopy = try c.decodeIfPresent(Bool.self,forKey:.trimmedCopy)
    isLive = try c.decodeIfPresent(Bool.self, forKey: .isLive)
    for sample in try c.decode([Sample].self, forKey: .samples) { add(sample) }
  }
  mutating func add(_ s: Sample) {
    if let last = samples.last {
      let dt = s.interval(after:last)
      // A compressed join retains both samples at one elapsed time.
      guard dt.isFinite, dt > 0 || (dt == 0 && s.interrupted == true && s.time > last.time) else { return }
      if dt > 0 {
        intervals += 1
        duration += dt
        minInterval = min(minInterval,dt)
        maxInterval = max(maxInterval,dt)
        if s.interrupted == true || dt > 2 { gaps += 1 } else { covered += dt }
        if dt <= 5 && s.interrupted != true {
          let first = (s.one.watts + last.one.watts) * dt / 7200
          let second = (s.two.watts + last.two.watts) * dt / 7200
          oneWh += first
          twoWh += second
          if dt > 2 { shortGaps += 1; estimatedWh += first + second }
          if let previous = last.input, let current = s.input {
            paired += dt
            inputWh += (previous.watts + current.watts) * dt / 7200
            pairedOutput += first + second
          }
        } else { skipped += dt }
      }
    }
    titlePower.accept(s.total)
    if let id = s.device1 { productLabels.insert(id) }
    if let id = s.device2 { productLabels.insert(id) }
    sampleCount += 1
    var stored = s
    stored.accumulated1 = oneWh
    stored.accumulated2 = twoWh
    samples.append(stored)
  }
  var csv: String { exportCSV(live: false) }
  func exportCSV(live: Bool) -> String {
    var text = ""
    csvRows(live: live) { text += $0 }
    return text
  }

  func writeCSV(to url: URL, live: Bool, progress: Progress? = nil) throws {
    progress?.totalUnitCount = Int64(samples.count + 1)
    if progress?.isCancelled == true { throw CancellationError() }
    let fm = FileManager.default
    let directory = try fm.url(for: .itemReplacementDirectory, in: .userDomainMask,
                               appropriateFor: url, create: true)
    defer { try? fm.removeItem(at: directory) }
    let temp = directory.appendingPathComponent("recording.csv")
    try Data().write(to: temp)
    let file = try FileHandle(forWritingTo: temp)
    var chunk = Data()
    var count = 0
    do {
      try csvRows(live: live) { row in
        if count.isMultiple(of:128) {
          if progress?.isCancelled == true { throw CancellationError() }
          progress?.completedUnitCount = Int64(count)
        }
        count += 1
        chunk.append(contentsOf: row.utf8)
        if chunk.count >= 65536 {
          try file.write(contentsOf: chunk)
          chunk.removeAll(keepingCapacity: true)
        }
      }
      try file.write(contentsOf: chunk)
      try file.close()
    } catch {
      try? file.close()
      throw error
    }
    // Cancellation before commit leaves an existing destination intact.
    progress?.isCancellable = false
    if progress?.isCancelled == true { throw CancellationError() }
    guard rename(temp.path, url.path) == 0 else {
      throw NSError(domain: NSPOSIXErrorDomain, code: Int(errno))
    }
    progress?.completedUnitCount = Int64(count)
  }

  func graphRow(_ index: Int, _ values: UnsafeMutablePointer<Double>) {
    let sample = samples[index]
    let first = samples[0]
    let seconds = sample.elapsed.map { $0 - (first.elapsed ?? 0) } ?? sample.time.timeIntervalSince(first.time)
    values[2] = sample.one.volts
    values[3] = sample.one.amps
    values[4] = sample.one.watts
    values[5] = sample.two.volts
    values[6] = sample.two.amps
    values[7] = sample.two.watts
    values[8] = sample.total
    values[9] = sample.input?.volts ?? .nan
    values[10] = sample.input?.amps ?? .nan
    values[11] = sample.input?.watts ?? .nan
    values[12] = seconds
    // Internal chart status. Keep estimates connected and exclusions broken.
    let interval = index > 0 ? sample.interval(after:samples[index-1]) : 0
    values[13] = index > 0 && (sample.interrupted == true || interval > 5) ? 1 : (interval > 2 ? 2 : 0)
    values[16] = sample.accumulated1 ?? 0
    values[17] = sample.accumulated2 ?? 0
    values[18] = sample.battery1.map(Double.init) ?? .nan
    values[19] = sample.battery2.map(Double.init) ?? .nan
  }

  private func csvRows(live: Bool, emit: (String) throws -> Void) rethrows {
    let fmt = ISO8601DateFormatter()
    fmt.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    let baseline = samples.first?.elapsed ?? 0.0
    try emit("source,utc,out1_V,out1_A,out1_W,out2_V,out2_A,out2_W,total_W,input_V,input_A,input_W,elapsed_s,interval_status,out1_factor,out2_factor,out1_Wh,out2_Wh,out1_battery_pct,out2_battery_pct\n")
    for (index, s) in samples.enumerated() {
        let delta = index == 0 ? 0 : s.interval(after:samples[index-1])
        let status = index == 0 ? "start" : (s.interrupted == true || delta > 5) ? "excluded" : delta > 2 ? "estimated" : "regular"
        let numbers = [
          s.one.volts, s.one.amps, s.one.watts, s.two.volts, s.two.amps, s.two.watts, s.total,
        ]
        let input = s.input.map { [String($0.volts), String($0.amps), String($0.watts)] } ?? ["","",""]
        let relative: String = s.elapsed.map { String($0 - baseline) } ?? ""
        let extra: [String] = [relative, status, String(s.one.factor ?? 1), String(s.two.factor ?? 1), String(s.accumulated1 ?? 0), String(s.accumulated2 ?? 0)]
        let levels = [s.battery1, s.battery2].map { $0.map(String.init) ?? "" }
        let row = [live ? "cable" : "demo", fmt.string(from: s.time)] + numbers.map { String($0) } + input + extra
        try emit((row + levels).joined(separator: ",") + "\n")
    }
  }
}

// Accept only explicit per-port values in V and A. Preserve unknown strings for local inspection.
extension Sample {
  static func decodePower(_ raw: String?) -> Sample? {
    guard let raw,
      let root = try? JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [String: Any]
    else { return nil }
    func port(_ label: String) -> Port? {
      guard let p = root[label] as? [String: Any],
        let v = p["volts"] as? Double, let a = p["amps"] as? Double,
        (0...60).contains(v), (0...10).contains(a), v * a <= 260
      else { return nil }
      return Port(volts: v, amps: a)
    }
    guard let one = port("OUT1"), let two = port("OUT2") else { return nil }
    return Sample(time: Date(), one: one, two: two)
  }
}

// C2C615U power fields. Layout based on the community ESPHome component
// tsunglung/esphome-cuktech-ble, revision 00c0d8f. Never parse raw GATT as telemetry.
struct CablePower {
  private let data: [UInt8]
  init?(_ text: String) {
    guard let bytes = Self.checked(text, length: 11) else { return nil }
    data = bytes
  }
  func battery(_ port: Int) -> Int? {
    guard (0...1).contains(port), data[1] & (1 << port) != 0, data[3+port] <= 100 else { return nil }
    return Int(data[3+port])
  }
  static func usb(_ text: String) -> [String?]? {
    guard let b = checked(text, length: 14) else { return nil }
    return [1,7].map { i -> String? in
      let v = Int(b[i])*256 + Int(b[i+1]), p = Int(b[i+2])*256 + Int(b[i+3])
      guard v > 0, v < 65535, p > 0, p < 65535 else { return nil }
      let name = [0x05ac:"Apple",0x18d1:"Google",0x04e8:"Samsung",0x045e:"Microsoft"][v] ?? "USB"
      return name + String(format: " %04X:%04X", v, p)
    }
  }
  static func checked(_ text: String, length: Int) -> [UInt8]? {
    let hex = Array(text.utf8)
    guard hex.count == 2*length, hex.allSatisfy({
      (48...57).contains($0) || (65...70).contains($0) || (97...102).contains($0)
    }) else { return nil }
    var bytes = [UInt8]()
    for i in stride(from: 0, to: hex.count, by: 2) {
      guard let byte = UInt8(String(decoding: hex[i..<(i+2)], as: UTF8.self), radix: 16)
      else { return nil }
      bytes.append(byte)
    }
    guard bytes.dropLast().reduce(UInt8(0), &+) == bytes.last else { return nil }
    return bytes
  }
  private func port(_ i: Int) -> Port? {
    func scaled(_ n: Int) -> Double { Double(Int(data[n]) * 256 + Int(data[n+1])) / 1000 }
    let v = scaled(i), a = scaled(i+2)
    guard v <= 60, a <= 10, v * a <= 260 else { return nil }
    return Port(volts: v, amps: a)
  }
  var input: Port? { port(5) }
  func outputs(at time: Date) -> Sample? {
    guard let a = port(1), let b = port(5) else { return nil }
    return Sample(time: time, one: a, two: b)
  }
}

extension Property {
  static let settings: [Property] = [.brightness,.display,.interval,.safe1,.safe2,.ufcs1,.ufcs2,.scp2,.lock,.page]
  var label: String { "\(service).\(id)" }
  func allowed(_ n: Int) -> Bool {
    guard Self.settings.contains(self) else { return false }
    if self == .interval { return [2,5,8,10].contains(n) }
    if self == .brightness { return (0...100).contains(n) }
    return n == 0 || n == 1
  }
}
extension SpecFrame.Result {
  var settingValue: Int? {
    guard status == 0, bytes.count == 1, type == 1 || type == 0,
      (key.allowed(Int(bytes[0])) || (key == .interval && bytes[0] == 0)) else { return nil }
    return Int(bytes[0])
  }
}
extension Property {
  var title: String {
    switch self {
    case .display: return "Screen display"
    case .brightness: return "Brightness"
    case .interval: return "Rotation interval"
    case .lock: return "Interface lock"
    case .page: return "Locked page"
    case .safe1: return "OUT1 safe charging"
    case .safe2: return "OUT2 safe charging"
    case .ufcs1: return "OUT1 UFCS"
    case .ufcs2: return "OUT2 UFCS"
    case .scp2: return "OUT2 SCP"
    default: return label
    }
  }
}

extension CablePower {
  func attached(_ index: Int) -> Bool { data[1] & (1 << index) != 0 }
}

struct Accessory {
  let raw: String
  var code: String { String(raw.split(separator: " ").last ?? "").uppercased() }
  var validProduct: Bool {
    let parts = code.split(separator:":",omittingEmptySubsequences:false)
    return parts.count == 2 && parts.allSatisfy {
      $0.utf8.count == 4 && $0.allSatisfy(\.isHexDigit) && (1...65534).contains(Int($0,radix:16) ?? 0)
    }
  }
  var name: String {
    switch code.uppercased() {
    case "05AC:7519": return "iPhone 17 Pro"
    case "05AC:7522": return "iPhone Duo"
    case "05AC:7122": return "iPad Mini A20 Pro"
    case "18D1:4EE1": return "Google Pixel"
    case "291A:110A": return "Anker Prime 26K 300W"
    case "04B4:F665": return "Anker Prime 27K 250W"
    case "291A:0001": return "Anker MagGo 2 Pro 10K 25W"
    default:
      let id = code.uppercased()
      guard id.utf8.count == 9, id.utf8.dropFirst(4).first == 58,
            UInt16(id.prefix(4), radix:16) != nil, UInt16(id.suffix(4), radix:16) != nil
      else { return "Unidentified device" }
      let brand = ["05AC":"Apple", "18D1":"Google", "04E8":"Samsung", "045E":"Microsoft"][String(id.prefix(4))] ?? "USB"
      return brand + " " + id
    }
  }
  var symbol: String {
    switch code.uppercased() {
    case "05AC:7519", "05AC:7522": return "iphone"
    case "05AC:7122": return "ipad"
    case "18D1:4EE1": return "rectangle.portrait"
    default: return "cable.connector"
    }
  }
}

struct Socket:Equatable {
  private(set) var id: String?
  private(set) var level: Int?
  private(set) var attached: Bool?
  private var lastID = Date.distantPast
  private var lastLevel = Date.distantPast
  private var identityCounter = -1
  private var levelCounter = -1
  private var disconnected = -1
  mutating func identify(_ next: String?, counter: Int, now: Date) {
    guard counter > disconnected, let next else { return }
    if next != id {
      if id != nil && levelCounter < counter { level = nil }
      identityCounter = counter
    }
    id = next
    lastID = now
  }
  mutating func observe(_ packet: CablePower, index: Int, counter: Int, now: Date) {
    lastLevel = now
    levelCounter = counter
    attached = packet.attached(index)
    if attached == false {
      disconnected = counter
      level = nil
      if identityCounter <= counter { id = nil }
    } else {
      level = packet.battery(index)
    }
  }
  mutating func expire(_ now: Date) {
    if now.timeIntervalSince(lastID) >= 4 { id = nil }
    if now.timeIntervalSince(lastLevel) >= 4 { level = nil; attached = nil }
  }
}

struct RollingPower {
  private var rows: [(Date,Double,Double)] = []
  mutating func add(_ sample: Sample) {
    let now = sample.time
    rows.removeAll { now.timeIntervalSince($0.0) >= 5 }
    guard let input = sample.input, input.watts >= 0.1 else {
      rows.removeAll()
      return
    }
    rows.append((now,input.watts,sample.total))
  }
  func values(at now: Date) -> (efficiency: Double, loss: Double)? {
    let recent = rows.filter { now.timeIntervalSince($0.0) < 5 }
    let input = recent.reduce(0.0) { $0 + $1.1 }
    let output = recent.reduce(0.0) { $0 + $1.2 }
    guard input > 0, output <= input else { return nil }
    return (output / input * 100, (input-output) / Double(recent.count))
  }
}

extension Session {
  static func eligible(_ history:[Session], excluding active:UUID?) -> Set<UUID> {
    Set(history.map(\.id).filter { $0 != active })
  }
  func devices(_ aliases:[String:String]) -> [String] {
    if isLive == false { return ["Demo"] }
    let labels = productLabels.sorted().map { raw -> String in
      let device = Accessory(raw:raw)
      return aliases[device.code] ?? device.name
    }
    return labels.isEmpty ? ["Unidentified device"] : labels
  }
}

enum PlotScale {
  static func ceiling(_ peak:Double) -> Double {
    let step:Double = peak < 10 ? 2 : peak < 40 ? 5 : peak < 100 ? 10 : 20
    return max(5,ceil(peak * 1.06 / step) * step)
  }
  static func nearest<C:Collection>(_ values:C, _ time:Date) -> Sample? where C.Element == Sample {
    guard let row = values.min(by:{ abs($0.time.timeIntervalSince(time)) < abs($1.time.timeIntervalSince(time)) }),
      abs(row.time.timeIntervalSince(time)) <= 2.5 else { return nil }
    return row
  }
}

struct PlotPoint: Identifiable {
  let reading:Sample
  let segment:Int
  var id:Date { reading.time }
  static func points<C:RandomAccessCollection>(_ rows:C, summarized:Int = 0) -> [PlotPoint] where C.Element == Sample, C.Index == Int {
    var segment = 0
    return rows.enumerated().map { index,row in
      if index > 0 {
        let previous = rows[index-1]
        let delta = row.time.timeIntervalSince(previous.time)
        if row.interrupted == true || (index > summarized && (row.interval(after:previous) > 5 || delta > 5 || delta <= 0)) { segment += 1 }
      }
      return PlotPoint(reading:row,segment:segment)
    }
  }
}

struct SignalSample:Codable {
  let time:Date
  let dbm:Int
  var interrupted:Bool? = nil
}

enum GraphKind:String, CaseIterable {
  case power = "Power", energy = "Accumulated energy", voltage = "Voltage", current = "Current", signal = "Bluetooth signal"
  var unit:String {
    switch self {
    case .power: return "W"
    case .energy: return "Wh"
    case .voltage: return "V"
    case .current: return "A"
    case .signal: return "dBm"
    }
  }
  var decimals:Int { self == .signal ? 0 : self == .energy ? 3 : 2 }
  func value(_ s:Sample, first:Bool) -> Double {
    let port = first ? s.one : s.two
    switch self {
    case .power: return port.watts
    case .voltage: return port.volts
    case .current: return port.amps
    case .energy: return (first ? s.accumulated1 : s.accumulated2) ?? 0
    case .signal: return 0
    }
  }
}

struct GraphGap {
  let start:Date, end:Date
  let duration:Double
  let estimatedWh:Double?
  init?(_ a:Sample,_ b:Sample) {
    let dt = b.interval(after:a)
    guard dt > 0, b.time > a.time, b.interrupted == true || dt > 2 else { return nil }
    start = a.time
    end = b.time
    duration = dt
    estimatedWh = b.interrupted == true || dt > 5 ? nil : (a.total + b.total) * dt / 7200
  }
}

struct GraphRow:Identifiable {
  var gap:GraphGap? = nil
  let time:Date
  let one:Double
  let two:Double?
  let segment:Int
  var id:Date { time }
}
struct GraphWindow {
  // Use exact endpoints so the first and last labels can face into the plot.
  var timeTicks:[Date] {
    let duration = end.timeIntervalSince(start)
    guard duration >= 4 else { return [start,end] }
    return [start] + (1...3).map { start.addingTimeInterval(duration * Double($0) / 4) } + [end]
  }

  let rows:[GraphRow]
  let bounds:ClosedRange<Double>
  let start:Date
  let end:Date
  let kind:GraphKind
  init(_ session:Session,_ type:GraphKind,seconds:Int) {
    kind = type
    let last = session.samples.last?.time ?? .distantPast
    let recent = max(last,session.signals.last?.time ?? .distantPast)
    let finish = recent == .distantPast ? Date() : recent
    let all = seconds == 0
    let origin = min(session.samples.origin?.time ?? finish, session.signals.origin?.time ?? finish)
    let from = all ? (origin < finish ? origin : finish.addingTimeInterval(-1)) : finish.addingTimeInterval(-Double(seconds))
    end = finish
    start = from
    if type == .signal {
      var section = 0
      var previous:Date?
      let visible = all ? session.signals.overview { var v = $0; v.interrupted = true; return v } : session.signals.window(from:from,through:finish) { $0.time }
      rows = visible.enumerated().map { index,sample in
        if let t = previous, sample.interrupted == true || ((!all || index > session.signals.prefixCount) && sample.time.timeIntervalSince(t) > 10) { section += 1 }
        previous = sample.time
        return GraphRow(time:sample.time,one:Double(sample.dbm),two:nil,segment:section)
      }
      let low = Double(visible.map(\.dbm).min() ?? -90)
      let high = Double(visible.map(\.dbm).max() ?? -40)
      bounds = (floor((low-3)/5)*5)...(ceil((high+3)/5)*5)
    } else {
      let visible = all ? session.samples.overview { var v = $0; v.interrupted = true; return v } : session.samples.window(from:from,through:finish) { $0.time }
      let points = PlotPoint.points(visible,summarized:all ? session.samples.prefixCount : 0)
      let prefix = all ? session.samples.prefixCount : 0
      rows = points.enumerated().map { index,p in
        let gap = index > prefix ? GraphGap(points[index-1].reading,p.reading) : nil
        return GraphRow(gap:gap,time:p.reading.time,one:type.value(p.reading,first:true),two:type.value(p.reading,first:false),segment:p.segment)
      }
      let peak = rows.reduce(0.0) { max($0,$1.one,$1.two ?? 0) }
      let minScale = type == .energy ? 0.001 : 0.01
      let scale = pow(10.0,floor(log10(max(minScale,peak)))) / 5
      let upper = peak >= 5 ? PlotScale.ceiling(peak) : max(minScale,ceil(peak*1.06/scale)*scale)
      bounds = 0...upper
    }
  }
  func displayBounds(waiting: Bool) -> ClosedRange<Double> {
    waiting && kind == .power ? 0...max(5, bounds.upperBound) : bounds
  }
  func gap(at time:Date) -> GraphGap? {
    rows.first { row in
      guard let gap = row.gap else { return false }
      return time > gap.start && time < gap.end
    }?.gap
  }
  func nearest(_ time:Date) -> GraphRow? {
    guard let row = rows.min(by:{abs($0.time.timeIntervalSince(time)) < abs($1.time.timeIntervalSince(time))}),
      abs(row.time.timeIntervalSince(time)) <= (kind == .signal ? 5 : 2.5) else { return nil }
    return row
  }
}


extension Session {
  // Saved segments overlap by one boundary reading. Replay each interval exactly once.
  static func restored(_ parts: [Session]) -> Session? {
    var result = Session(window:true)
    result.isLive = true
    for part in parts {
      guard part.isLive == true, let first = part.samples.first, first.elapsed != nil else { return nil }
      if let prior = result.samples.last {
        guard prior.time == first.time, prior.elapsed == first.elapsed else { return nil }
      }
      let overlap = result.samples.isEmpty ? 0 : 1
      for row in part.samples.dropFirst(overlap) { result.add(row) }
      result.signals.append(contentsOf:part.signals)

    }
    return result.samples.isEmpty ? nil : result
  }
}

enum LiveZoom {
  static func accepts(pointer:CGPoint, location:CGPoint, card:CGRect, viewport:CGRect,
                      dx:CGFloat, dy:CGFloat) -> Bool {
    let visible = card.intersection(viewport)
    return abs(dy) > abs(dx) && visible.contains(pointer) && visible.contains(location)
  }

  static func adjust(_ span:Double, steps:Double) -> Double {
    min(3600,max(10,span * pow(1.18,-steps)))
  }
}

// Select extrema from both traces and retain gap boundaries. Hover uses the original rows.
extension GraphWindow {
  var rendered:[GraphRow] {
    guard rows.count > 720 else { return rows }
    var result = [GraphRow]()
    let stride = (rows.count + 149) / 150
    var start = 0
    while start < rows.count {
      var end = start+1
      var low = start, high = start, low2 = start, high2 = start
      while end < min(rows.count,start+stride), rows[end].segment == rows[start].segment {
        if rows[end].one < rows[low].one { low = end }
        if rows[end].one > rows[high].one { high = end }
        if (rows[end].two ?? 0) < (rows[low2].two ?? 0) { low2 = end }
        if (rows[end].two ?? 0) > (rows[high2].two ?? 0) { high2 = end }
        end += 1
      }
      var keep:Set<Int> = [low,high]
      if rows[start].two != nil { keep.insert(low2); keep.insert(high2) }
      if start == 0 || rows[start-1].segment != rows[start].segment { keep.insert(start) }
      if end == rows.count || rows[end].segment != rows[start].segment { keep.insert(end-1) }
      for i in keep.sorted() { result.append(rows[i]) }
      start = end
    }
    return result
  }
}

struct PlotKey: Equatable {
  let id:UUID
  let samples:Int
  let last:Date?
  let signal:Date?
  let kind:GraphKind
  let seconds:Int
  init(_ s:Session,_ kind:GraphKind,_ seconds:Int) {
    id = s.id
    samples = s.sampleCount
    last = s.samples.last?.time
    signal = s.signals.last?.time
    self.kind = kind
    self.seconds = seconds
  }
}

final class PlotCache {
  private var cached:(PlotKey,GraphWindow,[GraphRow])?
  func get(_ session:Session,_ kind:GraphKind,_ seconds:Int) -> (PlotKey,GraphWindow,[GraphRow]) {
    let key = PlotKey(session,kind,seconds)
    if let cached, cached.0 == key { return cached }
    let window = GraphWindow(session,kind,seconds:seconds)
    let next = (key,window,window.rendered)
    cached = next
    return next
  }
}

// Zero selects the full recording. An equal-length preset would duplicate All.
func historyRanges(_ duration: Double) -> [Int] {
  [60,300,900].filter { Double($0) < duration } + [0]
}

func recordingCountLabel(total: Int, selected: Int) -> String {
  if selected > 0 { return "\(selected) of \(total) selected" }
  return total == 1 ? "1 recording" : "\(total) recordings"
}

func recordingDuration(_ duration: Double) -> String {
  let t = max(0,Int(duration))
  if t >= 3600 { return String(format:"%dh%02dm%02ds",t/3600,t/60%60,t%60) }
  if t >= 60 { return String(format:"%dm%02ds",t/60,t%60) }
  return "\(t)s"
}

func recordingTime(_ duration: Double) -> String {
  let t = max(0,Int(duration))
  return t < 3600 ? String(format:"%02d:%02d",t/60,t%60)
    : String(format:"%d:%02d:%02d",t/3600,t/60%60,t%60)
}

// Only confirmed power samples drive transitions. Never advance a timer from RSSI or wall time.
struct IdlePolicy: Equatable {
  var enabled = true, discard = true
  var threshold = 0.1, timeout = 120.0, before = 5.0, after = 5.0, confirmation = 3.0
  static func read(_ defaults:UserDefaults) -> Self {
    func value(_ key:String,_ fallback:Double) -> Double {
      (defaults.object(forKey:key) as? NSNumber)?.doubleValue ?? fallback
    }
    return Self(enabled: defaults.object(forKey:"idleEnabled") as? Bool ?? true,
                discard: defaults.object(forKey:"idleDiscard") as? Bool ?? true,
                threshold:value("idleThreshold",0.1),timeout:value("idleTimeout",120),
                before:value("idleBefore",5),after:value("idleAfter",5),
                confirmation:value("idleConfirmation",3))
  }
  func powered(_ row:Sample) -> Bool { max(row.one.watts,row.two.watts) > threshold }
}

struct IdleGate {
  enum Event { case waiting, start, append, finish }
  var active = false
  private var previous:Sample?, candidate:Sample?, idle:Sample?, lastPower:Sample?
  private(set) var pending = [Sample]()
  private(set) var remaining:Int?
  var label:String {
    if !active { return "Waiting for activity" }
    if let remaining { return "Idle · " + recordingTime(Double(remaining)) }
    return "Recording"
  }
  mutating func drain() -> [Sample] {
    let rows = pending
    pending = []
    return rows
  }
  mutating func accept(_ row:Sample, _ config:IdlePolicy) -> (Event,[Sample]) {
    let dt = previous.map { row.interval(after:$0) } ?? 0
    let gap = row.interrupted == true || dt > 2 || dt <= 0
    previous = row
    pending.append(row)
    if !config.enabled {
      active = true
      candidate = nil; idle = nil; remaining = nil; lastPower = row
      return (.append,drain())
    }
    let powered = config.powered(row)
    if !active {
      if gap || !powered { candidate = nil }
      if powered && candidate == nil { candidate = row }
      let anchor = candidate ?? row
      var expired = [Sample]()
      while let first = pending.first, anchor.interval(after:first) > config.before {
        if !config.discard { expired.append(first) }
        pending.removeFirst()
      }
      if let start = candidate, row.interval(after:start) >= config.confirmation {
        active = true; lastPower = row; candidate = nil
        return (.start,drain())
      }
      return (.waiting,expired)
    }
    if powered {
      lastPower = row; idle = nil; remaining = nil
      return (.append,drain())
    }
    if gap || idle == nil { idle = row }
    let left = config.timeout - row.interval(after:idle ?? row)
    remaining = max(0,Int(ceil(left)))
    if left <= 0 {
      // Retain recent, uncommitted standby readings when the timeout is short.
      let next = config.discard ? pending.filter { row.interval(after:$0) <= config.before } : [row]
      self = IdleGate()
      pending = next
      return (.finish,[])
    }
    // Delay the uncertain tail until activity resumes. A gap breaks consecutive idle evidence.
    if gap || row.interval(after:lastPower ?? idle ?? row) <= config.after {
      if lastPower == nil { lastPower = row }
      return (.append,drain())
    }
    return (.append,[])
  }
}

enum ActivitySetting: String {
  case threshold = "Activity threshold", confirmation = "Start confirmation"
  case timeout = "Idle timeout", before = "Before activity", after = "After activity"
  var presets:[Double] {
    switch self {
    case .threshold: return [0,0.01,0.05,0.1,0.2,0.5,1]
    case .confirmation: return [0,1,2,3,5,10,30]
    case .timeout: return [15,30,60,120,300,600]
    case .before,.after: return [0,2,5,10,15]
    }
  }
  private var range:ClosedRange<Int> {
    switch self {
    case .threshold: return 0...140
    case .confirmation: return 0...300
    case .timeout: return 1...3600
    case .before,.after: return 0...600
    }
  }
  var hint:String {
    if self == .threshold { return "0–140 W, up to 3 decimal places" }
    return "\(range.lowerBound)–\(range.upperBound) seconds or m:ss"
  }
  func parse(_ raw:String) -> Double? {
    let text = raw.trimmingCharacters(in:.whitespacesAndNewlines).replacingOccurrences(of:",",with:".")
    if self == .threshold {
      guard text.range(of:"^(?:[0-9]+(?:[.][0-9]{1,3})?|[.][0-9]{1,3})$",options:.regularExpression) != nil,
            let watts = Double(text), watts <= 140 else { return nil }
      return watts
    }
    let pieces = text.split(separator:":",omittingEmptySubsequences:false)
    guard pieces.count <= 2, pieces.allSatisfy({ !$0.isEmpty && $0.allSatisfy { $0 >= "0" && $0 <= "9" } }),
          let first = Int(pieces[0]), first <= range.upperBound else { return nil }
    var seconds = first
    if pieces.count == 2 {
      guard pieces[1].count == 2, let rest = Int(pieces[1]), rest < 60 else { return nil }
      seconds = first * 60 + rest
    }
    return range.contains(seconds) ? Double(seconds) : nil
  }
}

// The pinned live row and other locked segments never participate in a range.
struct RecordingSelection {
  static func bulkActions(selected: Int, eligible: Int) -> (selectAll: Bool, deselectAll: Bool) {
    (selected < eligible, selected > 0)
  }

  private(set) var ids = Set<UUID>()
  private var anchor: UUID?

  mutating func set(_ id: UUID, selected: Bool) {
    if selected {
      ids.insert(id)
      anchor = id
    } else {
      ids.remove(id)
      if anchor == id { anchor = nil }
    }
  }

  mutating func extend(to id: UUID, ordered: [UUID]) {
    guard let end = ordered.firstIndex(of: id) else { return }
    if let anchor, let start = ordered.firstIndex(of: anchor) {
      ids.formUnion(ordered[min(start,end)...max(start,end)])
    } else {
      set(id, selected: true)
    }
  }

  mutating func replace(with allowed: Set<UUID>) {
    ids = allowed
    anchor = nil
  }

  mutating func retain(_ allowed: Set<UUID>) {
    ids.formIntersection(allowed)
    if let anchor, !ids.contains(anchor) { self.anchor = nil }
  }
}

enum RecordingClick {
  static func accepts(_ point:CGPoint, count:Int, modified:Bool, controls:[CGRect]) -> Bool {
    count == 2 && !modified && !controls.contains { $0.contains(point) }
  }
}

enum ActivityPreset: String, CaseIterable {
  case sensitive = "Sensitive", extended = "Extended idle", standard = "Restore defaults", short = "Short sessions"

  func applying(to existing: IdlePolicy) -> IdlePolicy {
    var p = existing
    switch self {
    case .short: p.confirmation = 2; p.timeout = 15
    case .sensitive:
      p.threshold = 0.05; p.confirmation = 2; p.timeout = 15; p.before = 5; p.after = 5
    case .extended:
      p.confirmation = 3; p.timeout = 300; p.before = 5; p.after = 5
    case .standard: p = IdlePolicy(enabled: existing.enabled)
    }
    return p
  }

  static func matching(_ p: IdlePolicy) -> Self? {
    // Short sessions only sets two fields, so check more specific presets first.
    allCases.first { $0.applying(to: p) == p }
  }
}

struct SettingsQuery {
  static let sections = [
    "Recording activity": "automatic idle detection threshold power watts either output OUT1 OUT2 start confirmation timeout discard idle-only recordings buffers before after activity presets sensitive extended short sessions defaults charging continuous continuously readings leading first last sample keep both outputs idle periods long pauses immediate zero seconds above stay skip never reach confirmed stop",
    "Recording sync": "automatic synology file station NAS DSM server account folder certificate password sign in connection details last synced recent syncs on this Mac history uploads downloads deletions metadata cleanup clean up turn off automatically names recordings connection details",
    "Appearance": "theme system light dark contrast transparency motion follow macOS",
    "Storage": "recording previews clear cache local recordings size space show in Finder directory",
    "Connection": "connect to the saved cable on launch automatically reconnect retry notify on unexpected disconnect notifications defaults",
    "Device": "cable information C2C615U connection USB ID OUT1 OUT2 product MiBeacon firmware saved key keychain forget",
    "Diagnostics": "connection log checks copy report clear log events troubleshooting",
    "About": "Cuktech for macOS version build 10 cable ultra C2C615U"
  ]
  let terms: [String]
  init(_ text: String) { terms = text.split(whereSeparator: { $0.isWhitespace }).map(String.init) }
  var active: Bool { !terms.isEmpty }
  func matches(_ title: String) -> Bool {
    let text = title + " " + (Self.sections[title] ?? "")
    return terms.allSatisfy { text.range(of:$0, options:[.caseInsensitive,.diacriticInsensitive]) != nil }
  }
}
