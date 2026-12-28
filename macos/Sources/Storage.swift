import Foundation
import zlib

// Keep labels separate from the immutable measurements and their file dates.
struct RecordingNames {
  // An unchanged automatic title must never become a persistent custom name.
  static func change(from original:String, to draft:String) -> String? {
    let value = draft.trimmingCharacters(in:.whitespacesAndNewlines)
    return value == original ? nil : value
  }
  let defaults:UserDefaults
  func savedPart(_ id:UUID) -> Int {
    defaults.integer(forKey:"recordingPart." + id.uuidString)
  }
  func savePart(_ number:Int, for id:UUID) {
    let key = "recordingPart." + id.uuidString
    if number == 0 { defaults.removeObject(forKey:key) }
    else if number > savedPart(id) { defaults.set(number,forKey:key) }
  }
  func name(_ id:UUID) -> String? {
    defaults.string(forKey:"recordingName." + id.uuidString)
  }
  func set(_ draft:String, for id:UUID) {
    let key = "recordingName." + id.uuidString
    let value = draft.trimmingCharacters(in:.whitespacesAndNewlines)
    if value.isEmpty { defaults.removeObject(forKey:key) }
    else { defaults.set(value,forKey:key) }
  }
}

extension SessionHeader {
  static let recordingDate:DateFormatter = {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier:"en_US_POSIX")
    formatter.timeZone = .autoupdatingCurrent
    formatter.dateFormat = "MMM d, yyyy · h:mm a"
    return formatter
  }()
  var timestamp:String { start.map { Self.recordingDate.string(from:$0) } ?? "—" }
}

extension Session {
  // Like Android, retain both ports' extrema and the endpoints in 96 elapsed-time bins.
  // Track the segment at each candidate so even a discarded interruption breaks the line.
  func powerPreview() -> [Sample] {
    guard samples.count > 1, duration.isFinite, duration > 0 else { return [] }
    typealias Candidate = (index:Int, elapsed:Double, segment:Int)
    var candidates = [Candidate]()
    var points = [Sample]()
    var bin = -1, segment = 0, lastSegment = 0
    var elapsed = 0.0
    func flush() {
      candidates.sort { $0.index < $1.index }
      var previous = -1
      for item in candidates where item.index != previous {
        let sample = samples[item.index]
        points.append(Sample(time:sample.time, one:sample.one, two:sample.two,
                             elapsed:item.elapsed, interrupted:item.segment != lastSegment))
        previous = item.index
        lastSegment = item.segment
      }
    }
    for i in samples.indices {
      let row = samples[i]
      if i > 0 {
        let delta = row.interval(after:samples[i-1])
        elapsed += delta
        if row.interrupted == true || delta > 5 { segment += 1 }
      }
      let next = Int(elapsed / duration * 96)
      let current: Candidate = (i,elapsed,segment)
      if next != bin {
        flush()
        candidates = Array(repeating:current,count:6)
        bin = next
      } else {
        if row.one.watts < samples[candidates[1].index].one.watts { candidates[1] = current }
        if row.one.watts > samples[candidates[2].index].one.watts { candidates[2] = current }
        if row.two.watts < samples[candidates[3].index].two.watts { candidates[3] = current }
        if row.two.watts > samples[candidates[4].index].two.watts { candidates[4] = current }
        candidates[5] = current
      }
    }
    flush()
    return points
  }
}

// A compact preview lets the history list read just the header, even on cold launch.
struct SessionHeader: Codable, Identifiable {
  let id: UUID
  let revision: UUID
  let isLive: Bool?
  let merged: Bool?
  let trimmedCopy: Bool?
  let start: Date?
  let duration: Double?
  let count: Int
  let oneWh, twoWh: Double
  let devices: [String]
  private(set) var powerTitle: String?
  private(set) var preview: [Sample]
  private(set) var previewVersion: Int?
  let bytes: Int
  var wattHours: Double { oneWh + twoWh }

  // Each rollover copies the final reading to the next file. Match only unique
  // endpoints, independent of title, library sort order and device name.
  private struct Boundary: Hashable {
    let milliseconds: Double
    let v1, a1, f1, v2, a2, f2: Double
    init(_ row: Sample) {
      milliseconds = (row.time.timeIntervalSince1970 * 1000).rounded()
      v1 = row.one.volts
      a1 = row.one.amps
      f1 = row.one.factor ?? 1
      v2 = row.two.volts
      a2 = row.two.amps
      f2 = row.two.factor ?? 1
    }
  }

  struct Part {
    let number: Int
    let first: SessionHeader

    // Resolve dynamically so a rename, reset or synced edit never creates a
    // separate title revision for each continuation.
    func inherited(_ titles:RecordingNames, aliases:[String:String]) -> String? {
      guard number > 1 else { return nil }
      return titles.name(first.id) ?? first.displayTitle(aliases)
    }

    func title(_ id:UUID, _ titles:RecordingNames, aliases:[String:String], fallback:String) -> String {
      let base = titles.name(id) ?? inherited(titles,aliases:aliases) ?? fallback
      return "Part \(number) · " + base
    }
  }

  // Only a gap between survivors needs durable numbering. Deleting the first
  // or last part alone keeps the existing standalone/renumbering behavior.
  static func gapNumbers(_ headers:[Self], removing:Set<UUID>) -> [UUID:Int] {
    var result = [UUID:Int]()
    for chain in Dictionary(grouping:parts(headers), by:{ $0.value.first.id }).values {
      let kept = chain.filter { !removing.contains($0.key) }
      guard kept.count > 1, kept.count < chain.count else { continue }
      let numbers = kept.map { $0.value.number }
      guard numbers.max()! - numbers.min()! + 1 > kept.count else { continue }
      for (id,part) in kept { result[id] = part.number }
    }
    return result
  }

  // Save only the new head of a detached run, so subsequent renames still flow.
  // If that head has a different override, preserve the other inherited titles too.
  static func retainedTitles(_ headers:[Self], removing:Set<UUID>, aliases:[String:String],
                             name:(UUID)->String?) -> [UUID:String] {
    let chains = Dictionary(grouping:parts(headers), by:{ $0.value.first.id })
    var result = [UUID:String]()
    for (root, chain) in chains {
      guard chain.contains(where:{ removing.contains($0.key) }) else { continue }
      var detached = false, needsHead = false
      for (id,part) in chain.sorted(by:{ $0.value.number < $1.value.number }) {
        if removing.contains(id) { detached = true; needsHead = true; continue }
        guard detached else { continue }
        let title = name(root) ?? part.first.displayTitle(aliases)
        if let custom = name(id), !custom.isEmpty {
          if needsHead { detached = custom != title }
        } else {
          result[id] = title
          if needsHead { detached = false }
        }
        needsHead = false
      }
    }
    return result
  }

  static func parts(_ headers:[Self]) -> [UUID:Part] {
    let originals = headers.filter { $0.isLive == true && $0.merged != true && $0.trimmedCopy != true }
    let starts = Dictionary(grouping: originals.compactMap { entry in
      entry.preview.first.map { (Boundary($0), entry.id) }
    }, by: { $0.0 })
    let full = originals.filter { $0.count == 3600 }
    let ends = Dictionary(grouping: full.compactMap { $0.preview.last.map(Boundary.init) }, by: { $0 })
    var result = [UUID:Part]()
    for entry in full.sorted(by: { Self.before($1, $0) }) {
      guard let last = entry.preview.last, let start = entry.start, last.time > start else { continue }
      let end = Boundary(last)
      guard ends[end]?.count == 1, let matches = starts[end], matches.count == 1 else { continue }
      let part = result[entry.id] ?? Part(number:1,first:entry)
      result[entry.id] = part
      result[matches[0].1] = Part(number:part.number + 1,first:part.first)
    }
    return result
  }

  // Match the millisecond precision of the shared NAS format.
  static func before(_ a:Self, _ b:Self) -> Bool {
    let left = ((a.start ?? .distantPast).timeIntervalSince1970 * 1000).rounded()
    let right = ((b.start ?? .distantPast).timeIntervalSince1970 * 1000).rounded()
    if left != right { return left > right }
    if (a.merged == true) != (b.merged == true) { return a.merged == true }
    return a.id.uuidString < b.id.uuidString
  }

  init(_ session: Session, bytes: Int) {
    duration = session.duration
    id = session.id
    revision = UUID()
    isLive = session.isLive
    merged = session.merged
    trimmedCopy = session.trimmedCopy
    start = session.samples.first?.time
    count = session.samples.count
    oneWh = session.oneWh
    twoWh = session.twoWh
    self.bytes = bytes
    devices = session.productLabels.sorted()
    powerTitle = session.titlePower.title
    preview = session.powerPreview()
    previewVersion = 2
  }

  // Preserve the revision used by NAS sync. The derived preview lives outside the library.
  var needsRefresh: Bool {
    previewVersion == nil || (isLive == true && powerTitle == nil)
  }

  mutating func restorePreview(_ points: [Sample], power: String) {
    guard needsRefresh, points.count <= 582 else { return }
    if previewVersion == nil { preview = points }
    powerTitle = power
    previewVersion = 2
  }

  mutating func refreshPreview(from session: Session) {
    guard needsRefresh, session.id == id, session.samples.count == count else { return }
    restorePreview(previewVersion == nil ? session.powerPreview() : preview, power:session.titlePower.title)
  }

  func products(current:Session? = nil) -> [Accessory] {
    guard isLive == true else { return [] }
    let live = current.flatMap { $0.id == id ? $0 : nil }
    let labels = live.map { Array($0.productLabels) } ?? devices
    let codes = Set(labels.map { Accessory(raw:$0) }.filter(\.validProduct).map(\.code))
    return codes.sorted().map { Accessory(raw:$0) }
  }

  func title(_ names:[String:String], current:Session? = nil) -> String {
    if isLive != true { return "Demo" }
    let live = current.flatMap { $0.id == id ? $0 : nil }
    let labels = (live?.productLabels.map { $0 } ?? devices).map { Accessory(raw:$0) }
      .sorted { $0.code < $1.code }.map { device -> String in
      return (names[device.code] ?? device.name).trimmingCharacters(in:.whitespacesAndNewlines)
    }.filter { !$0.isEmpty && $0 != "Unidentified device" }
    return labels.isEmpty ? (live?.titlePower.title ?? powerTitle ?? "Cuktech session") : labels.joined(separator:" + ")
  }

  func displayTitle(_ names:[String:String], current:Session? = nil) -> String {
    (trimmedCopy == true ? "Trimmed · " : "") + (merged == true ? "Merged · " : "") + title(names,current:current)
  }
}

struct PreviewCache {
  private struct Cached: Codable {
    let points: [Sample]
    let power: String
  }
  let directory: URL

  private func key(_ header: SessionHeader) -> String {
    "\(header.id)-\(header.revision)-v3.json"
  }

  func prune(keeping headers: [SessionHeader]) {
    let fm = FileManager.default
    guard let names = try? fm.contentsOfDirectory(atPath:directory.path) else { return }
    let current = Set(headers.filter { $0.needsRefresh }.map(key))
    for name in names where !current.contains(name) && (name.hasSuffix("-v2.json") || name.hasSuffix("-v3.json")) {
      try? fm.removeItem(at:directory.appendingPathComponent(name))
    }
  }

  func refreshed(_ header: SessionHeader, load: () throws -> Session) throws -> SessionHeader {
    var result = header
    guard header.needsRefresh else { return result }
    let file = directory.appendingPathComponent(key(header))
    if let data = try? Data(contentsOf:file),
       let cached = try? JSONDecoder().decode(Cached.self, from:data), cached.points.count <= 582 {
      result.restorePreview(cached.points, power:cached.power)
      return result
    }
    result.refreshPreview(from:try load())
    if !result.needsRefresh, let power = result.powerTitle {
      try? FileManager.default.createDirectory(at:directory, withIntermediateDirectories:true)
      try? JSONEncoder().encode(Cached(points:header.previewVersion == nil ? result.preview : [], power:power)).write(to:file, options:.atomic)
    }
    return result
  }

  func clear() throws {
    if FileManager.default.fileExists(atPath:directory.path) {
      try FileManager.default.removeItem(at:directory)
    }
  }
}

// All operations are serialized by Studio. Each atomic file contains a big-endian
// header length, binary plist summary, and lossless zlib-compressed session JSON.
struct SessionStore: Sendable {
  let root: URL
  var directory: URL { root.appendingPathComponent("Recordings-v1") }
  private func path(_ id:UUID) -> URL { directory.appendingPathComponent(id.uuidString + ".ctz") }
  private var fm: FileManager { .default }
  enum Failure: Error { case corrupt, compression, unavailable }

  private struct UnsupportedLibrary: LocalizedError {
    var errorDescription: String? {
      "Open this library once in Cuktech 0.26.9 to convert Sessions.json before continuing."
    }
  }

  func prepare() throws -> [SessionHeader] {
    if !fm.fileExists(atPath:directory.path) {
      // Never create an empty library over an unconverted archive.
      guard !fm.fileExists(atPath:root.appendingPathComponent("Sessions.json").path)
      else { throw UnsupportedLibrary() }
      try fm.createDirectory(at:directory,withIntermediateDirectories:true)
    }
    return try fm.contentsOfDirectory(at:directory,includingPropertiesForKeys:nil)
      .filter { $0.pathExtension == "ctz" }.map { file in
        let handle = try FileHandle(forReadingFrom:file)
        defer { try? handle.close() }
        let item = try header(handle)
        guard file.lastPathComponent == path(item.id).lastPathComponent else { throw Failure.corrupt }
        return item
      }.sorted(by:SessionHeader.before)
  }

  func save(_ session:Session) throws -> SessionHeader { try write(session,to:path(session.id)) }
  func load(_ id:UUID) throws -> Session {
    let value = try read(path(id))
    guard value.id == id else { throw Failure.corrupt }
    return value
  }
  func delete(_ id:UUID) throws { try fm.removeItem(at:path(id)) }

  private func write(_ session:Session,to url:URL) throws -> SessionHeader {
    let raw = try JSONEncoder().encode(session)
    let item = SessionHeader(session,bytes:raw.count)
    let header = try PropertyListEncoder().encode(item)
    guard header.count <= 4194304, raw.count <= 268435456 else { throw Failure.compression }
    var length = compressBound(UInt(raw.count))
    var packed = Data(count:Int(length))
    let code = packed.withUnsafeMutableBytes { out in raw.withUnsafeBytes { src in
      compress2(out.bindMemory(to:UInt8.self).baseAddress,&length,
                src.bindMemory(to:UInt8.self).baseAddress,UInt(raw.count),Z_BEST_SPEED)
    }}
    guard code == Z_OK else { throw Failure.compression }
    var size = UInt32(header.count).bigEndian
    var file = Data(bytes:&size,count:4)
    file.append(header)
    file.append(packed.prefix(Int(length)))
    try file.write(to:url,options:.atomic)
    return item
  }

  private func header(_ handle:FileHandle) throws -> SessionHeader {
    guard let prefix = try handle.read(upToCount:4),prefix.count == 4 else { throw Failure.corrupt }
    let length = prefix.reduce(0) { $0*256 + Int($1) }
    guard (1...4194304).contains(length), let data = try handle.read(upToCount:length),
          data.count == length else { throw Failure.corrupt }
    return try PropertyListDecoder().decode(SessionHeader.self,from:data)
  }
  private func read(_ file:URL) throws -> Session {
    let handle = try FileHandle(forReadingFrom:file)
    defer { try? handle.close() }
    let item = try header(handle)
    guard (1...268435456).contains(item.bytes),let packed = try handle.readToEnd(), !packed.isEmpty
    else { throw Failure.corrupt }
    var length = UInt(item.bytes)
    var raw = Data(count:item.bytes)
    let code = raw.withUnsafeMutableBytes { out in packed.withUnsafeBytes { src in
      uncompress(out.bindMemory(to:UInt8.self).baseAddress,&length,
                 src.bindMemory(to:UInt8.self).baseAddress,UInt(packed.count))
    }}
    guard code == Z_OK, length == item.bytes else { throw Failure.corrupt }
    let result = try JSONDecoder().decode(Session.self,from:raw)
    guard result.id == item.id, result.samples.count == item.count else { throw Failure.corrupt }
    return result
  }
}

enum MergeError: LocalizedError {
  case incomplete, mixed, overlap, clock, limit
  var errorDescription:String? {
    switch self {
    case .incomplete: return "Choose at least two different recordings with complete power readings."
    case .mixed: return "Choose either demo or cable recordings."
    case .overlap: return "These sessions overlap. Choose non-overlapping recordings."
    case .clock: return "A recording contains a clock change."
    case .limit: return "Merge fewer sessions. The limit is 100,000 power and signal readings combined."
    }
  }
}

extension Session {
  static func merge(_ parts:[Session], removeGaps:Bool = false) throws -> Session {
    guard parts.count >= 2, Set(parts.map(\.id)).count == parts.count,
          parts.allSatisfy({ !$0.samples.isEmpty && $0.samples.count == $0.sampleCount })
    else { throw MergeError.incomplete }
    var result = Session()
    result.merged = true
    result.isLive = parts[0].isLive == true
    var signals = [SignalSample]()
    for part in parts.sorted(by:{ $0.samples[0].time < $1.samples[0].time }) {
      guard (part.isLive == true) == result.isLive else { throw MergeError.mixed }
      let first = part.samples[0]
      let prior = result.samples.last
      let shared = prior?.time == first.time && prior?.one == first.one && prior?.two == first.two &&
        prior?.input == first.input && prior?.device1 == first.device1 && prior?.device2 == first.device2 &&
        prior?.battery1 == first.battery1 && prior?.battery2 == first.battery2
      if let prior, first.time <= prior.time && !(shared && part.samples.count > 1) { throw MergeError.overlap }
      var elapsed = (prior?.elapsed ?? 0) + (removeGaps ? 0 : prior.map { first.time.timeIntervalSince($0.time) } ?? 0)
      for i in part.samples.indices {
        var sample = part.samples[i]
        if i == 0 {
          if shared { continue }
          sample.interrupted = prior != nil
        } else {
          let previous = part.samples[i-1]
          guard sample.time > previous.time else { throw MergeError.clock }
          elapsed += sample.interval(after:previous)
        }
        sample.elapsed = elapsed
        result.add(sample)
      }
      for (i,var signal) in part.signals.enumerated() {
        if i == 0 && prior != nil && !shared { signal.interrupted = true }
        signals.append(signal)
      }
    }
    result.signals.append(contentsOf:signals.sorted { $0.time < $1.time })
    return result
  }
}

// Cache just the last library projection. Live readings only change membership
// when the selected output first delivers energy or the active UUID changes.
final class RecordingResults {
  struct Key: Equatable {
    let query, order: String
    let port: Int
    let starred, unsynced: Bool
    let active: UUID?
    let activeMatches: Bool?
    let protected: Set<UUID>
    let names: [String:String]
    var activeTitle: String? = nil
  }
  struct Page {
    let rows: [SessionHeader]
    let allowed: Set<UUID>
  }
  private var previous: (Key, Page)?
  func invalidate() { previous = nil }
  func page(_ key: Key, build: () -> [SessionHeader]) -> Page {
    if let previous, previous.0 == key { return previous.1 }
    let rows = build()
    let page = Page(rows:rows, allowed:Set(rows.lazy.map(\.id)).subtracting(key.protected))
    previous = (key,page)
    return page
  }
}

// Only the stored interruption flag denotes a break. Decimation alone can
// leave consecutive preview points many minutes apart.
extension Array where Element == Sample {
  var previewBreaks: [Range<Double>] {
    guard let start = first, let end = last else { return [] }
    let span = end.interval(after:start)
    guard span.isFinite, span > 0 else { return [] }
    return zip(self,dropFirst()).compactMap { before, after in
      guard after.interrupted == true else { return nil }
      let left = before.interval(after:start) / span
      let right = after.interval(after:start) / span
      guard left >= 0, right <= 1, right > left else { return nil }
      return left..<right
    }
  }
}

struct DiskUsage: Equatable {
  var count = 0
  var bytes: Int64 = 0
  static func read(_ directory: URL, extension suffix: String) throws -> Self {
    let keys: Set<URLResourceKey> = [.fileSizeKey, .isRegularFileKey, .isSymbolicLinkKey]
    let files: [URL]
    do {
      files = try FileManager.default.contentsOfDirectory(at:directory, includingPropertiesForKeys:Array(keys))
    } catch CocoaError.fileReadNoSuchFile { return Self() }
    var result = Self()
    for url in files where url.pathExtension == suffix {
      let attrs = try url.resourceValues(forKeys:keys)
      guard attrs.isRegularFile == true, attrs.isSymbolicLink != true else { continue }
      result.count += 1
      result.bytes += Int64(attrs.fileSize ?? 0)
    }
    return result
  }
}
