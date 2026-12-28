import Foundation

#if canImport(FoundationNetworking)
  import FoundationNetworking
#endif

let metadata = "Cuktech Metadata"
func helper(_ s: String) -> Bool {
  s == revisionName || USBName.code(s) != nil || s.hasSuffix(".deleted") || s.hasSuffix(".idx") || s.hasSuffix(".name") || s.hasSuffix(".part")
}
private let prefix = "cuktech-v1-"
private let indexPrefix = "cuktech-deletions-v1-"
private func validID(_ s: String) -> Bool { UUID(uuidString: s)?.uuidString.lowercased() == s }
private func digestPart(_ name: String) -> String {
  String(name.split(separator: "-").last!.prefix(64))
}
private func recordingID(_ name: String) -> String? {
  guard name.hasPrefix(prefix) else { return nil }
  let id = String(name.dropFirst(prefix.count).prefix(36))
  guard validID(id) else { return nil }
  let suffix = String(name.dropFirst(prefix.count + 36))
  return suffix.range(
    of: "^(?:[.]deleted|-(?:[0-9]{15}-[0-9a-f]{64}[.]name|[0-9a-f]{64}[.](?:bin|part)))$",
    options: .regularExpression) != nil ? id : nil
}
func legacyHelper(_ name: String) -> Bool {
  (helper(name) && recordingID(name) != nil) || isIndex(name)
    || (name.hasSuffix(".ref") && recordingID(String(name.dropLast(4)) + ".bin") != nil)
}
private func isIndex(_ s: String) -> Bool {
  s.range(of: "^cuktech-deletions-v1-[0-9a-f]{64}[.]idx$", options: .regularExpression) != nil
}
private func groupedRecordings(_ names:Set<String>) -> [String:[String]] {
  var groups = [String:[String]]()
  for name in names {
    if let id = recordingID(name) { groups[id, default:[]].append(name) }
  }
  return groups
}
private func marker(_ id: String) -> Data { Data("Cuktech deletion v1 \(id)".utf8) }
private func archive(_ ids: Set<String>) -> Data {
  Data(("Cuktech deletions v1\n" + ids.sorted().joined(separator: "\n") + "\n").utf8)
}

protocol SyncFolder {
  func names() async throws -> Set<String>
  func fetch(_ name: String) async throws -> Data
  func put(_ name: String, _ data: Data) async throws
  func remove(_ name: String) async throws
}
func requiresNASSignIn(_ code: Int) -> Bool { (400...499).contains(code) }

let revisionName = "cuktech-revision-v1.rev"

// A revision is a hint only. It can never authorize an upload or deletion.
final class RevisionFolder: SyncFolder {
  private let remote: SyncFolder
  private var listed = false
  private var changed = false
  private var baseline: Data?
  init(_ remote: SyncFolder) { self.remote = remote }

  func names() async throws -> Set<String> {
    var names = try await remote.names()
    listed = names.remove(revisionName) != nil
    return names
  }
  func fetch(_ name: String) async throws -> Data { try await remote.fetch(name) }
  func put(_ name: String, _ bytes: Data) async throws {
    try await remote.put(name,bytes)
    changed = true
  }
  func remove(_ name: String) async throws {
    try await remote.remove(name)
    changed = true
  }
  private func revision() async throws -> Data {
    let bytes = try await remote.fetch(revisionName)
    try checkedSync(bytes.count == 36 && validID(String(decoding:bytes,as:UTF8.self)),
      "Invalid recording revision marker.")
    return bytes
  }
  func needsSync() async throws -> Bool {
    guard let baseline else { return true }
    return try await revision() != baseline
  }
  @MainActor func exchange(_ work: (SyncFolder) async throws -> Void) async throws {
    // Never acknowledge another writer's revision that arrived during the listing.
    let before = try? await revision()
    changed = false
    listed = false
    try await work(self)
    if changed || !listed {
      try await remote.put(revisionName,Data(UUID().uuidString.lowercased().utf8))
    }
    baseline = before
  }
}

func revisionInterval(recordings:Bool, minimized:Bool) -> Double {
  minimized ? 60 : recordings ? 5 : 30
}

extension SyncFolder {
  func verified(_ name: String) async throws -> Data {
    let data = try await fetch(name)
    try checkedSync(data.count <= Wire.limit)
    if name.hasSuffix(".deleted"), let id = recordingID(name) {
      try checkedSync(data == marker(id))
    } else {
      try checkedSync(data.fingerprint == digestPart(name))
    }
    return data
  }
  func publish(_ name: String, _ data: Data) async throws {
    try checkedSync(data.count <= Wire.limit)
    try await put(name, data)
    let copy = try await fetch(name)
    try checkedSync(copy == data)
  }
}

@MainActor protocol LocalLibrary: AnyObject {
  var history: [SessionHeader] { get }
  func locked(_ id: UUID) -> Bool
  func load(_ id: UUID) async throws -> Session
  func install(_ s: Session) async throws
  func erase(_ id: UUID) async throws
  func savedPart(_ id: UUID) -> Int
  func savePart(_ number:Int, _ id:UUID)
  func title(_ id: UUID) -> String
  func setTitle(_ text: String, _ id: UUID)
}

struct MetadataCleanup: Identifiable {
  let id = UUID()
  var markers = 0, titles = 0, indexes = 0, saved = 0
  var summary: String {
    let removed = markers + titles + indexes
    guard removed > 0 else { return "No redundant metadata found." }
    let delta = saved < 0 ? "Metadata increased by \(-saved) bytes." : "Metadata reduced by \(saved) bytes."
    return """
      Deletion markers consolidated · \(markers)
      Old name files removed · \(titles)
      Superseded indexes removed · \(indexes)

      Files removed · \(removed)
      \(delta)
      """
  }
}

// Per-destination ledger. Only an explicit verified marker or deletion index can remove data.
struct SyncLedger {
  let prefs: UserDefaults
  let scope: String
  init(_ identity: String, prefs: UserDefaults = .standard) {
    self.prefs = prefs
    scope = "nas.v1." + identity + "."
  }
  func value(_ key: String) -> String { prefs.string(forKey: scope + key) ?? "" }
  func save(_ key: String, _ text: String = "") {
    if text.isEmpty {
      prefs.removeObject(forKey: scope + key)
    } else {
      prefs.set(text, forKey: scope + key)
    }
  }
  func number(_ key: String) -> Int64 { Int64(value(key)) ?? 0 }
  func ids(_ key: String) -> Set<String> {
    let p = scope + key
    return Set(
      prefs.dictionaryRepresentation().keys.filter { $0.hasPrefix(p) }.map {
        String($0.dropFirst(p.count))
      }.filter(validID))
  }
  func deleted(_ id: String) -> Bool { !value("delete." + id).isEmpty }
  // An unseen manual edit on another client must outrank this automatic fallback.
  func retainTitle(_ id:String) {
    let previous = Int64(value("name." + id).dropFirst(prefix.count + 37).prefix(15)) ?? 0
    save("dirty." + id,String(max(previous + 1,number("dirty." + id))))
  }
  func renamed(_ id: String) {
    let previous = Int64(value("name." + id).dropFirst(prefix.count + 37).prefix(15)) ?? 0
    save(
      "dirty." + id,
      String(
        max(Int64(Date().timeIntervalSince1970 * 1000), previous + 1, number("dirty." + id) + 1)))
  }
  // Title changes do not invalidate a verified recording file.
  func syncedFilename(_ header: SessionHeader) -> String? {
    let id = header.id.uuidString.lowercased()
    guard !deleted(id), value("revision." + id) == header.revision.uuidString else { return nil }
    let name = value("key." + id)
    guard name.hasSuffix(".bin"), recordingID(name) == id else { return nil }
    return name
  }

  func pending(_ header:SessionHeader) -> Bool {
    let id = header.id.uuidString.lowercased()
    return value("revision." + id) != header.revision.uuidString || number("dirty." + id) > 0
      || RecordingNames(defaults:prefs).savedPart(header.id) > number("part." + id)
  }
  @MainActor func run(
    _ remote: SyncFolder, _ local: LocalLibrary, now: Int64 = Int64(Date().timeIntervalSince1970),
    sealed:Set<UUID> = [], deferCompaction:Bool = false, report:SyncProgress = SyncProgress(), progress:(UUID?) -> Void = { _ in }
  ) async throws {
    let names = try await remote.names()
    let (indexes, groups) = await Task.detached(priority:.utility) {
      (names.filter(isIndex), groupedRecordings(names))
    }.value
    try Task.checkCancellation()
    let (archived, _) = try await history(remote, indexes)
    var eligible = Set<String>()
    let headers = Dictionary(
      uniqueKeysWithValues: local.history.map { ($0.id.uuidString.lowercased(), $0) })
    // A no-op comparison must not redraw every visible badge for each file.
    let all = Set(headers.keys).union(groups.keys).union(ids("delete."))
    // Receive verified deletions before resolving names. Publish local deletions last.
    let incoming = all.filter { headers[$0] != nil && (archived.contains($0) || names.contains(prefix + $0 + ".deleted")) }
    let outgoing = all.subtracting(incoming).filter { deleted($0) }
    let order = Array(incoming) + Array(all.subtracting(incoming).subtracting(outgoing)) + Array(outgoing)
    for (index,id) in order.enumerated() {
      if index > 0 && index.isMultiple(of:32) { await Task.yield() }
      try Task.checkCancellation()
      guard let uuid = UUID(uuidString: id) else { continue }
      let uploadOnly = sealed.contains(uuid) && headers[id] != nil
      guard uploadOnly || !local.locked(uuid) else { continue }
      let files = groups[id] ?? []
      let base = prefix + id
      let tomb = base + ".deleted"
      if headers[id] == nil && files.isEmpty && archived.contains(id)
        && value("delete." + id) == "sent"
      {
        continue
      }
      if uploadOnly && (files.contains(tomb) || archived.contains(id) || deleted(id)) { continue }
      if files.contains(tomb) || archived.contains(id) || deleted(id) {
        progress(uuid)
        if files.contains(tomb) {
          _ = try await remote.verified(tomb)
          let first = number("seen." + id)
          if archived.contains(id) || (first > 0 && now - first >= 604800) {
            eligible.insert(id)
          } else if first == 0 || first > now {
            save("seen." + id, String(now))
          }
        } else if !archived.contains(id) {
          try await remote.publish(tomb, marker(id))
          report.deleted(uuid)
          save("seen." + id, String(now))
        }
        if local.locked(uuid) { continue }
        if headers[id] != nil {
          let numbers = SessionHeader.gapNumbers(local.history,removing:[uuid])
          let retained = SessionHeader.retainedTitles(local.history, removing:[uuid],
            aliases:prefs.dictionary(forKey:"usbNames") as? [String:String] ?? [:],
            name:{ local.title($0).isEmpty ? nil : local.title($0) })
          try await local.erase(uuid)
          local.savePart(0,uuid)
          for (child,number) in numbers { local.savePart(number,child) }
          report.deleted(uuid)
          for (child,text) in retained where !local.locked(child) && local.title(child).isEmpty {
            let key = child.uuidString.lowercased()
            let latest = groups[key]?.filter { $0.hasSuffix(".name") }.max()
            if let latest, latest != value("name." + key) { continue }
            local.setTitle(text, child)
            retainTitle(key)
          }
        }
        save("delete." + id, "sent")
        for key in ["name.", "dirty.", "key.", "revision.", "part."] { save(key + id) }
        for n in files where n != tomb {
          _ = try await remote.verified(n)
          try await remote.remove(n)
          if n.hasSuffix(".bin") { report.deleted(uuid) }
        }
        continue
      }
      let bins = files.filter { $0.hasSuffix(".bin") }
      if bins.count >= 2 { progress(uuid) }
      try checkedSync(bins.count < 2, "Conflicting recording copies. Both were preserved.")
      let bin = bins.first
      if let header = headers[id] {
        let revision = header.revision.uuidString
        if bin == nil || value("key." + id) != bin || value("revision." + id) != revision {
          progress(uuid)
          let s = try await local.load(uuid)
          let bytes = try await Task.detached(priority: .utility) { try Wire.encode(s) }.value
          let key = base + "-" + bytes.fingerprint + ".bin"
          if let bin {
            let copy = try await remote.verified(bin)
            if copy != bytes {
              // Older Android versions omit battery fields. Compare canonical data.
              let canonical = try await Task.detached(priority: .utility) {
                try Wire.encode(Wire.decode(copy, id: uuid))
              }.value
              try checkedSync(
                canonical == bytes, "Recording conflict. Local and NAS copies were preserved.")
            }
          } else {
            guard !deleted(id), uploadOnly || !local.locked(uuid) else { continue }
            try await remote.publish(key, bytes)
            report.counts.uploads += 1
          }
          save("key." + id, bin ?? key)
          save("revision." + id, revision)
        }
      } else if let bin {
        progress(uuid)
        let bytes = try await remote.verified(bin)
        let s = try await Task.detached(priority: .utility) { try Wire.decode(bytes, id: uuid) }
          .value
        guard !deleted(id), !local.locked(uuid) else { continue }
        try await local.install(s)
        report.counts.downloads += 1
        save("key." + id, bin)
        save("revision." + id, local.history.first { $0.id == uuid }?.revision.uuidString ?? "")
      } else {
        continue
      }
      if uploadOnly || deleted(id) || local.locked(uuid) { continue }
      // Sidecars carry only the recording ID and original ordinal. Never
      // interpret a part marker as a recording, a title or a deletion.
      var ordinal = local.savedPart(uuid)
      let partFiles = files.filter { $0.hasSuffix(".part") }
      let partPrefix = "part:" + id + ":"
      for file in partFiles {
        if ordinal > 0 && file == base + "-" + Data((partPrefix + String(ordinal)).utf8).fingerprint + ".part" { continue }
        let body = try await remote.verified(file)
        guard body.count <= 64, let text = String(data:body,encoding:.utf8),
              let n = Int(text.dropFirst(partPrefix.count)), (1...2147483647).contains(n),
              text == partPrefix + String(n) else { throw SyncFailure("Invalid recording part number.") }
        ordinal = max(ordinal,n)
      }
      if ordinal > 0 && !local.locked(uuid) && !deleted(id) {
        if ordinal > local.savedPart(uuid) { local.savePart(ordinal,uuid) }
        let body = Data((partPrefix + String(ordinal)).utf8)
        let file = base + "-" + body.fingerprint + ".part"
        if !partFiles.contains(file) { try await remote.publish(file,body) }
        if number("part." + id) != ordinal { save("part." + id,String(ordinal)) }
      }
      let latest = files.lazy.filter { $0.hasSuffix(".name") }.max()
      let text = local.title(uuid)
      if latest == nil && !text.isEmpty && number("dirty." + id) == 0 { renamed(id) }
      let dirty = number("dirty." + id)
      if dirty > 0 {
        let bytes = Data(("title:" + text).utf8)
        try checkedSync(bytes.count <= 4096, "Shorten the recording name to sync it.")
        let next = base + "-" + String(format: "%015lld", dirty) + "-" + bytes.fingerprint + ".name"
        if latest == nil || next > latest! {
          progress(uuid)
          try await remote.publish(next, bytes)
          report.counts.names += 1
          if number("dirty." + id) == dirty {
            save("name." + id, next)
            save("dirty." + id)
          }
          continue
        }
      }
      if let latest, dirty > 0 || latest != value("name." + id) {
        progress(uuid)
        let data = try await remote.verified(latest)
        guard data.count <= 4096, let title = String(data: data, encoding: .utf8),
          title.hasPrefix("title:")
        else { throw SyncFailure("Invalid NAS recording title.") }
        if !deleted(id) && !local.locked(uuid) && number("dirty." + id) == dirty {
          local.setTitle(String(title.dropFirst(6)), uuid)
          report.counts.names += 1
          save("name." + id, latest)
          save("dirty." + id)
        }
      }
    }
    progress(nil)
    try await exchangeProducts(remote,names,report)
    if !deferCompaction {
      _ = try await compact(remote, indexes, archived, eligible, previousBytes:0)
    }
  }

  private func history(_ remote: SyncFolder, _ indexes: Set<String>) async throws -> (Set<String>, Int) {
    var archived = Set<String>()
    var byteCount = 0
    for index in indexes {
      let data = try await remote.verified(index)
      let ids = Set(
        String(decoding: data, as: UTF8.self).split(separator: "\n").dropFirst().map(String.init))
      try checkedSync(!ids.isEmpty && ids.allSatisfy(validID) && data == archive(ids))
      archived.formUnion(ids)
      byteCount += data.count
    }
    return (archived, byteCount)
  }

  private func compact(_ remote: SyncFolder, _ indexes: Set<String>, _ archived: Set<String>,
                       _ eligible: Set<String>, previousBytes: Int) async throws -> MetadataCleanup {
    var report = MetadataCleanup()
    guard !eligible.isEmpty || indexes.count > 1 else { return report }
    let data = archive(archived.union(eligible))
    let key = indexPrefix + data.fingerprint + ".idx"
    report.saved = previousBytes - data.count
    for id in eligible {
      try Task.checkCancellation()
      let bytes = try await remote.verified(prefix + id + ".deleted")
      report.saved += bytes.count
    }
    if indexes.contains(key) {
      let existing = try await remote.verified(key)
      try checkedSync(existing == data)
    } else {
      try await remote.publish(key, data)
    }
    for id in eligible {
      try Task.checkCancellation()
      try await remote.remove(prefix + id + ".deleted")
      save("seen." + id)
      report.markers += 1
    }
    for n in indexes where n != key {
      try Task.checkCancellation()
      try await remote.remove(n)
      report.indexes += 1
    }
    return report
  }

  // Re-list after the successful sync so its new markers and titles are included.
  func cleanup(_ remote: SyncFolder) async throws -> MetadataCleanup {
    let names = try await remote.names()
    let indexes = names.filter(isIndex)
    let (archived, bytes) = try await history(remote, indexes)
    let groups = groupedRecordings(names)
    var markers = Set<String>(), stale = [String]()
    var titleBytes = 0
    for (id, files) in groups {
      if files.contains(prefix + id + ".deleted") {
        markers.insert(id)
        continue
      }
      guard !archived.contains(id), files.filter({ $0.hasSuffix(".bin") }).count == 1 else { continue }
      let titles = files.filter { $0.hasSuffix(".name") }
      guard titles.count > 1, let winner = titles.max() else { continue }
      // Keep the same revision/hash winner as sync, even for a cleared title.
      for name in titles {
        try Task.checkCancellation()
        let data = try await remote.verified(name)
        try checkedSync(data.count <= 4096 && String(data:data,encoding:.utf8)?.hasPrefix("title:") == true,
                        "Invalid NAS recording title.")
        if name != winner {
          stale.append(name)
          titleBytes += data.count
        }
      }
    }
    let products = Dictionary(grouping:names.filter { USBName.code($0) != nil }) { USBName.code($0)! }
    for versions in products.values where versions.count > 1 {
      let winner = versions.max()
      for file in versions {
        try Task.checkCancellation()
        let data = try await remote.verified(file)
        _ = try USBName.decode(file,data)
        if file != winner { stale.append(file); titleBytes += data.count }
      }
    }
    var report = try await compact(remote, indexes, archived, markers, previousBytes:bytes)
    for name in stale {
      try Task.checkCancellation()
      try await remote.remove(name)
      report.titles += 1
    }
    report.saved += titleBytes
    return report
  }
}

struct Destination: Codable, Equatable {
  var ip = "", port = "5001", folder = "", user = "", pin = ""
  var identity: String { Data([ip, port, user, folder].joined(separator: "\n").utf8).fingerprint }
  func endpoint() throws -> URL {
    let target = cleanedEndpoint()
    let parts = target.ip.split(separator: ".", omittingEmptySubsequences: false)
    guard parts.count == 4, parts.allSatisfy({ UInt8($0).map(String.init) == String($0) })
    else {
      throw SyncFailure(
        "Enter an IPv4 address only, such as 192.0.2.1. Put the port in the next field.")
    }
    guard let number = UInt16(target.port), number > 0, String(number) == target.port
    else { throw SyncFailure("Enter an HTTPS port from 1 to 65535, such as 5001.") }
    guard let url = URL(string: "https://\(target.ip):\(number)/webapi/") else {
      throw SyncFailure("Could not form the DSM address.")
    }
    return url
  }

  // Strip clipboard framing without deleting ordinary spaces during editing.
  static func singleLine(_ text: String) -> String {
    text.trimmingCharacters(
      in: CharacterSet.newlines.union(
        CharacterSet(charactersIn: "\t\u{FEFF}\u{200B}\u{200E}\u{200F}\u{2060}")))
  }

  func cleanedEndpoint() -> Self {
    var d = self
    let edges = CharacterSet.whitespacesAndNewlines.union(
      CharacterSet(charactersIn: "\u{FEFF}\u{200B}\u{200E}\u{200F}\u{2060}"))
    d.ip = ip.trimmingCharacters(in: edges)
    while d.ip.hasSuffix("\\") { d.ip.removeLast() }
    d.port = port.trimmingCharacters(in: edges)
    return d
  }

  func cleaned() -> Self {
    var d = cleanedEndpoint()
    let edges = CharacterSet.whitespacesAndNewlines.union(
      CharacterSet(charactersIn: "\u{FEFF}\u{200B}"))
    d.user = user.trimmingCharacters(in: edges)
    d.folder = folder.trimmingCharacters(in: edges)
    while d.folder.count > 1 && d.folder.hasSuffix("/") { d.folder.removeLast() }
    d.pin = pin.filter { !$0.isWhitespace && $0 != ":" }.lowercased()
    return d
  }

  func validate() throws {
    _ = try endpoint()
    try checkedSync(!user.isEmpty, "Enter your DSM username.")
    try checkedSync(
      folder.hasPrefix("/") && folder != "/",
      "Enter a File Station path starting with a shared folder, such as /home/Recordings.")
    let parts = folder.dropFirst().split(separator: "/", omittingEmptySubsequences: false)
    try checkedSync(
      !parts.contains { $0.isEmpty || $0 == "." || $0 == ".." },
      "Remove empty folders, . or .. from the File Station path.")
    try checkedSync(
      !folder.contains { $0.isNewline || ($0.asciiValue ?? 255) < 32 },
      "Remove line breaks or control characters inside the folder path.")
    try checkedSync(
      !folder.contains { "\\,\"[]*?".contains($0) },
      "The folder path contains an unsupported character. Use forward slashes and omit quotes.")
    try checkedSync(
      pin.isEmpty || (pin.count == 64 && pin.allSatisfy { $0.isHexDigit }),
      "Check the SHA-256 fingerprint.")
  }
  func validateTest(password: String, code: String) throws {
    try validate()
    try checkedSync(!password.isEmpty, "Enter your DSM password.")
    try checkedSync(
      code.utf8.count == 6 && code.utf8.allSatisfy { (48...57).contains($0) },
      "Enter a fresh six-digit authenticator code.")
  }
}

// HTTP/1.1 response framing for a single pinned request with Connection: close.
enum StationResponse {
  static let maxBytes = Wire.limit + 1024 * 1024
  static func parse(_ bytes: Data) throws -> Data {
    let end = Data("\r\n\r\n".utf8)
    let line = Data("\r\n".utf8)
    guard bytes.count <= maxBytes, let split = bytes.range(of: end), split.lowerBound <= 65536
    else { throw SyncFailure("Incomplete or oversized DSM response.") }
    let rows = String(decoding: bytes[..<split.lowerBound], as: UTF8.self).components(
      separatedBy: "\r\n")
    let first = rows[0].split(separator: " ")
    guard first.count >= 2, first[0].hasPrefix("HTTP/1."), let code = Int(first[1]) else {
      throw SyncFailure("Expected a DSM HTTPS response.")
    }
    guard code == 200 else {
      throw SyncFailure(
        "DSM returned HTTP \(code). Check the direct DSM port. Redirects are blocked.")
    }
    var headers = [String: String]()
    for row in rows.dropFirst() {
      guard let colon = row.firstIndex(of: ":") else { throw SyncFailure("Malformed HTTP header.") }
      let key = row[..<colon].lowercased()
      if ["content-length", "transfer-encoding"].contains(key) && headers[key] != nil {
        throw SyncFailure("Ambiguous response length.")
      }
      headers[key] = row[row.index(after: colon)...].trimmingCharacters(in: .whitespaces)
        .lowercased()
    }
    var body = bytes[split.upperBound...]
    if let encoding = headers["transfer-encoding"] {
      try checkedSync(
        encoding == "chunked" && headers["content-length"] == nil, "Unsupported response encoding.")
      var output = Data()
      while let r = body.range(of: line) {
        let field = String(decoding: body[..<r.lowerBound], as: UTF8.self).prefix { $0 != ";" }
        guard let size = Int(field, radix: 16), size >= 0, size <= Wire.limit - output.count else {
          throw SyncFailure("Invalid DSM chunk length.")
        }
        body = body[r.upperBound...]
        if size == 0 {
          try checkedSync(
            body.starts(with: line) || body.range(of: end) != nil, "Incomplete DSM response.")
          return output
        }
        try checkedSync(
          body.count >= size + 2 && body.dropFirst(size).starts(with: line),
          "Incomplete DSM download.")
        output.append(body.prefix(size))
        body = body.dropFirst(size + 2)
      }
      throw SyncFailure("Incomplete DSM download.")
    }
    if let length = headers["content-length"] {
      try checkedSync(Int(length) == body.count, "Incomplete DSM download.")
    }
    try checkedSync(body.count <= Wire.limit, "DSM response exceeds 16 MiB.")
    return Data(body)
  }
}

// Match Android URLEncoder for form values. DSM field names such as otp_code,
// _sid and folder_path must retain their underscores on the wire.
enum DSMForm {
  // Match Android. DSM needs the cookie before it parses multipart bodies.
  static func request(_ url: URL, _ fields: [String: String], _ file: (String, Data)? = nil) throws
    -> URLRequest
  {
    var request = URLRequest(url: url)
    request.httpMethod = "POST"
    request.httpShouldHandleCookies = false
    var params = fields
    if let sid = params.removeValue(forKey: "_sid") {
      guard !sid.isEmpty,
        sid.utf8.allSatisfy({
          (65...90).contains($0) || (97...122).contains($0) || (48...57).contains($0)
            || "._~+/=-".utf8.contains($0)
        })
      else {
        throw SyncFailure("Invalid DSM session ID.")
      }
      request.setValue("id=" + sid, forHTTPHeaderField: "Cookie")
      if let token = params["SynoToken"], !token.isEmpty {
        guard token.utf8.allSatisfy({ (33...126).contains($0) }) else {
          throw SyncFailure("Invalid DSM token.")
        }
        request.setValue(token, forHTTPHeaderField: "X-SYNO-TOKEN")
      }
    }
    if let (name, data) = file {
      // DSM routes multipart uploads using the leading fields. Match FileStation.kt.
      let order = ["api", "version", "method", "SynoToken", "path", "create_parents"]
      let boundary = "Cuktech" + UUID().uuidString
      var body = Data()
      func line(_ s: String) { body.append(contentsOf: (s + "\r\n").utf8) }
      for key in order + params.keys.filter({ !order.contains($0) }).sorted() {
        guard let val = params[key] else { continue }
        line("--" + boundary)
        line("Content-Disposition: form-data; name=\"\(key)\"")
        line("")
        line(val)
      }
      line("--" + boundary)
      line("Content-Disposition: form-data; name=\"file\"; filename=\"\(name)\"")
      line("Content-Type: application/octet-stream")
      line("")
      body.append(data)
      line("")
      line("--" + boundary + "--")
      request.httpBody = body
      request.setValue(
        "multipart/form-data; boundary=" + boundary, forHTTPHeaderField: "Content-Type")
    } else {
      request.httpBody = DSMForm.encode(params)
      request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
    }
    return request
  }

  static func pinnedMessage(_ request: URLRequest, host: String) throws -> Data {
    guard let path = request.url?.path, let body = request.httpBody,
      let type = request.value(forHTTPHeaderField: "Content-Type")
    else { throw SyncFailure("Invalid NAS request.") }
    var headers =
      "POST \(path) HTTP/1.1\r\nHost: \(host)\r\nContent-Type: \(type)\r\nContent-Length: \(body.count)\r\n"
    for key in ["Cookie", "X-SYNO-TOKEN"] {
      if let value = request.value(forHTTPHeaderField: key) { headers += "\(key): \(value)\r\n" }
    }
    headers += "Accept-Encoding: identity\r\nConnection: close\r\n\r\n"
    var message = Data(headers.utf8)
    message.append(body)
    return message
  }

  static func encode(_ values: [String: String]) -> Data {
    let safe = CharacterSet(
      charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.-*_")
    func escape(_ text: String) -> String {
      text.addingPercentEncoding(withAllowedCharacters: safe)!.replacingOccurrences(
        of: "%20", with: "+")
    }
    return Data(values.map { escape($0.key) + "=" + escape($0.value) }.joined(separator: "&").utf8)
  }

  static func login(user: String, password: String, otp: String, device: String, enroll: Bool)
    -> [String: String]
  {
    var login = [
      "account": user, "passwd": password, "session": "FileStation", "format": "sid",
      "enable_syno_token": "yes",
    ]
    if device.isEmpty {
      login["otp_code"] = otp
      if enroll { login["enable_device_token"] = "yes" }
    } else {
      login["device_id"] = device
    }
    if enroll || !device.isEmpty { login["device_name"] = "Cuktech Mac" }
    return login
  }
}

// History stores counts and a bounded error category only. Never persist server responses.
struct SyncCounts: Codable, Equatable {
  var uploads = 0, downloads = 0, names = 0, deletions = 0
  var changed: Bool { self != SyncCounts() }
}
final class SyncProgress {
  var counts = SyncCounts()
  private var deletions = Set<UUID>()
  func deleted(_ id: UUID) {
    if deletions.insert(id).inserted { counts.deletions += 1 }
  }
}

struct SyncEvent: Codable, Identifiable {
  enum Issue: String, Codable {
    case login = "Sign-in required", network = "Connection failed", files = "File or verification error"
    case check = "Update check failed", other = "Sync error"
  }
  let id: UUID
  let date: Date
  let automatic: Bool
  let duration: Double
  let counts: SyncCounts
  let issue: Issue?
  var result: String {
    if let issue { return (counts.changed ? "Partial" : "Failed") + " · " + issue.rawValue }
    return counts.changed ? "Complete" : "No changes"
  }
}

struct SyncJournal {
  let prefs: UserDefaults
  let key: String
  init(_ destinationHash:String, prefs:UserDefaults = .standard) {
    self.prefs = prefs
    key = "nas.recent." + destinationHash
  }
  func read() -> [SyncEvent] {
    guard let data = prefs.data(forKey:key) else { return [] }
    return (try? JSONDecoder().decode([SyncEvent].self,from:data)) ?? []
  }
  func clear() { prefs.removeObject(forKey:key) }
  func append(start:Date, automatic:Bool, counts:SyncCounts, issue:SyncEvent.Issue?) -> [SyncEvent] {
    var events = read()
    if automatic, !counts.changed, issue == nil, let last = events.first,
       last.automatic, !last.counts.changed, last.issue == nil { events.removeFirst() }
    let now = Date()
    events.insert(SyncEvent(id:UUID(),date:now,automatic:automatic,
      duration:max(0,now.timeIntervalSince(start)),counts:counts,issue:issue),at:0)
    events = Array(events.prefix(50))
    if let data = try? JSONEncoder().encode(events) { prefs.set(data,forKey:key) }
    return events
  }
}

// Same immutable UTF-8 format as Android. An empty name is an explicit reset.
private struct USBName {
  let code: String
  let revision: Int64
  let text: String
  var stamp: String { String(format:"%015lld",revision) }
  var bytes: Data { Data("usb:\(code):\(stamp):\(text)".utf8) }
  var file: String {
    "cuktech-usb-v1-" + code.replacingOccurrences(of:":",with:"") + "-" + stamp + "-" + bytes.fingerprint + ".alias"
  }

  static func code(_ file:String) -> String? {
    guard file.hasPrefix("cuktech-usb-v1-"),
          file.range(of:"^cuktech-usb-v1-[0-9A-F]{8}-[0-9]{15}-[0-9a-f]{64}[.]alias\\z",options:.regularExpression) != nil else { return nil }
    let hex = file.split(separator:"-")[3]
    let id = String(hex.prefix(4)) + ":" + hex.suffix(4)
    return Accessory(raw:id).validProduct ? id : nil
  }

  static func decode(_ file:String, _ data:Data) throws -> Self {
    guard data.count <= 4096, let id = code(file),
          let revision = Int64(file.split(separator:"-")[4]), revision < 253402300800000,
          let body = String(data:data,encoding:.utf8) else { throw SyncFailure("Invalid NAS device name.") }
    let prefix = "usb:\(id):\(file.split(separator:"-")[4]):"
    try checkedSync(body.hasPrefix(prefix),"Invalid NAS device name.")
    return Self(code:id,revision:revision,text:String(body.dropFirst(prefix.count)))
  }
}

extension SyncLedger {
  private func products() -> [String:USBName] {
    let names = prefs.dictionary(forKey:"usbNames") as? [String:String] ?? [:]
    let versions = (prefs.dictionary(forKey:"usbNameVersions") as? [String:NSNumber] ?? [:]).mapValues(\.int64Value)
    var result = [String:USBName]()
    for id in Set(names.keys).union(versions.keys) {
      let device = Accessory(raw:id)
      guard device.validProduct, device.code == id else { continue }
      let text = names[id] ?? "", rev = versions[id] ?? 0
      if rev > 0 || !text.isEmpty { result[id] = USBName(code:id,revision:rev,text:text) }
    }
    return result
  }

  var pendingProducts: Int {
    products().values.filter { value("usbSeen." + $0.code) != $0.file }.count
  }

  @MainActor fileprivate func exchangeProducts(_ remote:SyncFolder, _ names:Set<String>, _ report:SyncProgress) async throws {
    let groups = Dictionary(grouping:names.filter { USBName.code($0) != nil }) { USBName.code($0)! }
    let local = products()
    for code in Set(groups.keys).union(local.keys) {
      try Task.checkCancellation()
      let current = local[code]
      let latest = groups[code]?.max()
      let key = "usbSeen." + code
      if let current, current.file > (latest ?? "") {
        try checkedSync(current.bytes.count <= 4096,"Shorten the USB device name.")
        try await remote.publish(current.file,current.bytes)
        save(key,current.file)
        report.counts.names += 1
      } else if let latest, current?.file != latest || value(key) != latest {
        let incoming = try USBName.decode(latest,try await remote.verified(latest))
        guard products()[code]?.file == current?.file else { continue }
        if current?.file != latest {
          var aliases = prefs.dictionary(forKey:"usbNames") as? [String:String] ?? [:]
          var versions = (prefs.dictionary(forKey:"usbNameVersions") as? [String:NSNumber] ?? [:]).mapValues(\.int64Value)
          aliases[code] = incoming.text.isEmpty ? nil : incoming.text
          versions[code] = incoming.revision
          prefs.set(aliases,forKey:"usbNames")
          prefs.set(versions,forKey:"usbNameVersions")
          report.counts.names += 1
        }
        save(key,latest)
      }
    }
  }
}
