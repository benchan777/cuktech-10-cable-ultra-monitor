import Foundation

final class FolderMock: SyncFolder {
  var files = [String: Data]()
  var writes = 0
  var duringTitleUpload: (@MainActor () -> Void)?
  var corrupt = false
  var corruptIndexes = false
  func names() async throws -> Set<String> { Set(files.keys) }
  func fetch(_ n: String) async throws -> Data {
    guard let d = files[n] else { throw SyncFailure("Missing file") }
    return corrupt || (corruptIndexes && n.hasSuffix(".idx")) ? Data() : d
  }
  func put(_ n: String, _ d: Data) async throws {
    precondition(n == revisionName || files[n] == nil)
    if n.hasSuffix(".name") { await duringTitleUpload?() }
    files[n] = d
    writes += 1
  }
  func remove(_ n: String) async throws { precondition(files.removeValue(forKey: n) != nil) }
}
@MainActor final class LocalMock: LocalLibrary {
  var history = [SessionHeader]()
  var items = [UUID: Session]()
  var titles = [UUID: String]()
  var ordinals = [UUID:Int]()
  func savedPart(_ id:UUID) -> Int { ordinals[id] ?? 0 }
  func savePart(_ number:Int, _ id:UUID) { ordinals[id] = number }
  var active = false
  func locked(_ id: UUID) -> Bool { active }
  func load(_ id: UUID) async throws -> Session { items[id]! }
  func install(_ s: Session) async throws {
    items[s.id] = s
    history.append(SessionHeader(s, bytes: 1))
  }
  func erase(_ id: UUID) async throws {
    items.removeValue(forKey: id)
    history.removeAll { $0.id == id }
    titles.removeValue(forKey: id)
  }
  func title(_ id: UUID) -> String { titles[id] ?? "" }
  func setTitle(_ text: String, _ id: UUID) { titles[id] = text }
}
@main struct Checks {
  @MainActor static func main() async throws {
    func parsed(_ response: String) throws -> Data {
      try StationResponse.parse(Data(("HTTP/1.1 " + response).utf8))
    }
    let simple = try parsed("200 OK\r\nContent-Length: 3\r\n\r\nabc")
    let chunks = try parsed("200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nab\r\n1;ext=1\r\nc\r\n0\r\n\r\n")
    precondition(simple == Data("abc".utf8) && simple == chunks)
    for malformed in ["302 Found\r\nLocation: /other\r\n\r\n","200 OK\r\nContent-Length: 4\r\n\r\nabc",
      "200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nab\r\n",
      "200 OK\r\nTransfer-Encoding: chunked\r\nContent-Length: 0\r\n\r\n0\r\n\r\n"] {
      precondition((try? parsed(malformed)) == nil)
    }
    print("PASS • NAS response framing, redirects, ambiguous and incomplete downloads")
    // Certificate preview only needs a host and port. No connection is made here.
    func fields(_ parameters: [String:String]) -> Set<String> {
      Set(String(decoding:DSMForm.encode(parameters),as:UTF8.self).components(separatedBy:"&"))
    }
    let endpoint = URL(string:"https://example.invalid:5001/webapi/entry.cgi")!
    let sid = "test+id/._~-=="
    for method in ["list", "upload", "download", "delete", "logout"] {
      let req = try DSMForm.request(endpoint, ["method":method,"_sid":sid,"SynoToken":"testToken"],
                                    method == "upload" ? ("test.bin",Data([0,255])) : nil)
      precondition(req.value(forHTTPHeaderField:"Cookie") == "id=" + sid)
      precondition(req.value(forHTTPHeaderField:"X-SYNO-TOKEN") == "testToken")
      precondition(!req.httpShouldHandleCookies && req.url?.query == nil)
      let packet = try DSMForm.pinnedMessage(req,host:"example.invalid:5001")
      let range = packet.range(of:Data("\r\n\r\n".utf8))!
      let headers = String(decoding:packet[..<range.lowerBound],as:UTF8.self)
      precondition(headers.contains("\r\nCookie: id=\(sid)\r\n"))
      precondition(headers.contains("\r\nX-SYNO-TOKEN: testToken\r\n"))
      let payload = packet[range.upperBound...]
      precondition(payload == req.httpBody && payload.range(of:Data(sid.utf8)) == nil)
      precondition(payload.range(of:Data("_sid".utf8)) == nil && payload.range(of:Data("testToken".utf8)) != nil)
      if method == "upload" { precondition(payload.range(of:Data([0,255])) != nil) }
    }
    // Compare the complete body to Android's multipart writer, including binary file bytes.
    for helperFile in [true, false] {
      let ordered = [("api","SYNO.FileStation.Upload"), ("version","2"), ("method","upload")]
        + (helperFile ? [] : [("SynoToken","testToken")])
        + [("path",helperFile ? "/home/My Files/Cuktech Metadata" : "/home/My Files"),
           ("create_parents", helperFile ? "true" : "false")]
      var params = Dictionary(uniqueKeysWithValues: ordered.reversed())
      params["_sid"] = sid
      let fileBytes = Data([0,13,10,255])
      let req = try DSMForm.request(endpoint,params,("test.bin",fileBytes))
      let boundary = req.value(forHTTPHeaderField:"Content-Type")!.components(separatedBy:"boundary=")[1]
      var expected = Data()
      for (key,value) in ordered {
        expected.append(contentsOf:"--\(boundary)\r\nContent-Disposition: form-data; name=\"\(key)\"\r\n\r\n\(value)\r\n".utf8)
      }
      expected.append(contentsOf:"--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"test.bin\"\r\nContent-Type: application/octet-stream\r\n\r\n".utf8)
      expected.append(fileBytes)
      expected.append(contentsOf:"\r\n--\(boundary)--\r\n".utf8)
      precondition(req.httpBody == expected)
      let wire = try DSMForm.pinnedMessage(req,host:"example.invalid:5001")
      precondition(wire.suffix(expected.count) == expected)
    }
    print("PASS • File Station multipart order, optional token, metadata and binary payload")
    let fresh = try DSMForm.request(endpoint, ["method":"login"])
    precondition(fresh.value(forHTTPHeaderField:"Cookie") == nil && fresh.value(forHTTPHeaderField:"X-SYNO-TOKEN") == nil)
    for bad in [["_sid":"a;b"],["_sid":"a\r\nX: b"],["_sid":"a","SynoToken":"a\nb"]] {
      precondition((try? DSMForm.request(endpoint,bad)) == nil)
    }
    let login = DSMForm.login(user:"test_user",password:"a +&%=é",otp:"001234",device:"",enroll:false)
    precondition(fields(login) == ["account=test_user","passwd=a+%2B%26%25%3D%C3%A9","session=FileStation","format=sid","enable_syno_token=yes","otp_code=001234"])
    let enrollment = fields(DSMForm.login(user:"a",password:"b",otp:"000123",device:"",enroll:true))
    precondition(enrollment.isSuperset(of:["enable_device_token=yes","device_name=Cuktech+Mac","otp_code=000123"]))
    let trusted = DSMForm.login(user:"a",password:"b",otp:"",device:"test+id",enroll:false)
    precondition(trusted["otp_code"] == nil && fields(trusted).contains("device_id=test%2Bid"))
    precondition(fields(["_sid":"id","folder_path":"/home/My Files"]) == ["_sid=id","folder_path=%2Fhome%2FMy+Files"])
    print("PASS • DSM sign-in, leading-zero 2FA, trusted device and File Station form encoding")
    let cleanEndpoint = Destination(ip:"192.0.2.1",port:"5001")
    for value in ["192.0.2.1","5001","/home/My Files","demo","001234","ab:cd:ef","folder "] {
      precondition(Destination.singleLine("\u{FEFF}\n"+value+"\r\n\u{200B}") == value)
    }
    precondition(Destination(ip:"192.0.2.1\\\r\n").cleanedEndpoint() == cleanEndpoint)
    precondition(Destination.singleLine("") == "")
    print("PASS • NAS paste cleanup preserves names, spaces and leading zeros")
    for edge in [" ", "\r\n", "\t", "\u{200B}", "\u{FEFF}", "\u{00A0}", "\u{200E}"] {
      let pasted = Destination(ip:edge+"192.0.2.1"+edge,port:edge+"5001"+edge)
      let url = try pasted.endpoint()
      precondition(url.absoluteString == "https://192.0.2.1:5001/webapi/")
      precondition(pasted.cleanedEndpoint() == cleanEndpoint && pasted.cleaned() == cleanEndpoint)
    }
    for ip in ["", "192.0.2.256", "192.0.2.1:5001", "192.0.2.1/","192.0.2. 1","192.0.2.01"] {
      do { _ = try Destination(ip:ip).endpoint(); fatalError() }
      catch { precondition(error.localizedDescription.contains("IPv4")) }
    }
    for port in ["","0","65536","5 001","-1"] {
      do { _ = try Destination(ip:"192.0.2.1",port:port).endpoint(); fatalError() }
      catch { precondition(error.localizedDescription.contains("HTTPS port")) }
    }
    print("PASS • credential-free certificate endpoint validation and pasted address cleanup")
    let folder = "/home/Custom App Storage/Cuktech 10 Ultra Cable"
    let input = Destination(ip:"192.0.2.1",folder:folder,user:"demo")
    try input.validateTest(password:"test",code:"123456")
    for path in [folder+"/", " \n"+folder+"\r\n", "\u{FEFF}"+folder+"/\u{200B}"] {
      var pasted=input
      pasted.folder=path
      let cleaned=pasted.cleaned()
      try cleaned.validate()
      precondition(cleaned == input)
    }
    for path in ["/","home","/home/../bad","/home//bad","/home/a\nb"] {
      var bad=input
      bad.folder=path
      precondition((try? bad.cleaned().validate()) == nil)
    }
    precondition((try? input.validateTest(password:"",code:"123456")) == nil)
    precondition((try? input.validateTest(password:"test",code:"12X456")) == nil)
    print("PASS • File Station paths with spaces, pasted whitespace, trailing slashes and invalid input")

    let root = URL(fileURLWithPath: CommandLine.arguments[1])
    var s = Session()
    s.merged = true
    s.trimmedCopy = true
    s.isLive = true
    let p = Port(volts: 10, amps: 2)
    for n in 0...2 {
      let time = Date(timeIntervalSince1970: 1_700_000_000 + Double(n))
      s.add(
        Sample(
          time: time, one: p, two: p, input: p, elapsed: Double(min(1, n)),
          device1: "Apple 05AC:7122", device2: "Google 18D1:4EE1", battery1: 65, interrupted: n == 2
        ))
      s.signals.append(SignalSample(time: time, dbm: -45, interrupted: n == 2))
    }
    let wire = try Wire.encode(s)
    let copy = try Wire.decode(wire, id: s.id)
    precondition(
      copy.samples.count == 3 && copy.duration == 1 && copy.wattHours == s.wattHours
        && copy.signals.last?.interrupted == true)
    precondition(
      copy.samples.first?.device2 == "Google 18D1:4EE1" && copy.samples.first?.battery1 == 65)
    precondition((try? Wire.decode(wire.dropLast(), id: s.id)) == nil)
    if CommandLine.arguments.contains("--interop") {
      try wire.write(to: root.appendingPathComponent("mac.bin"))
      let android = try Data(contentsOf: root.appendingPathComponent("android.bin"))
      let a = try Wire.decode(android, id: UUID())
      precondition(
        a.samples.count == 2 && a.samples.first?.battery2 == 82 && a.signals.first?.dbm == -40
          && a.duration == 1)
      let roundtrip = try Wire.encode(a)
      precondition(roundtrip == android)
      print("PASS • Android writer → Swift reader → byte-identical Android binary")
    }
    for code in [106,107,119,150] { precondition(!requiresNASSignIn(code)) }
    for code in [400,403,404,406] { precondition(requiresNASSignIn(code)) }
    let shared = FolderMock()
    let firstClient = RevisionFolder(shared), secondClient = RevisionFolder(shared)
    try await firstClient.exchange { _ = try await $0.names() }
    try await firstClient.exchange { _ = try await $0.names() }
    let quiet = try await firstClient.needsSync()
    precondition(!quiet && shared.writes == 1)
    try await secondClient.exchange {
      _ = try await $0.names()
      try await $0.put("example", Data([1]))
    }
    let detected = try await firstClient.needsSync()
    precondition(detected && shared.writes == 3)
    try await firstClient.exchange { _ = try await $0.names() }
    try await secondClient.exchange { try await $0.remove("example") }
    let removed = try await firstClient.needsSync()
    precondition(removed && shared.writes == 4)
    precondition(revisionInterval(recordings: true, minimized: false) == 5)
    precondition(revisionInterval(recordings: false, minimized: false) == 30)
    precondition(revisionInterval(recordings: true, minimized: true) == 60)
    let remote = FolderMock()
    let a = LocalMock()
    let b = LocalMock()
    let name = UUID().uuidString
    let prefs = UserDefaults(suiteName: name)!
    defer { prefs.removePersistentDomain(forName: name) }
    do {
      let ledger = SyncLedger("usb",prefs:prefs)
      let folder = FolderMock(), local = LocalMock()
      let code = "04B4:F6E8"
      let filename = "cuktech-usb-v1-04B4F6E8-001800000000000-7c45c5adea0827156c0783c63dd6283106b709b0e0c2d184e3cf7061fb02b89f.alias"
      func set(_ text:String, _ clock:Int64) {
        prefs.set(text.isEmpty ? [:] : [code:text],forKey:"usbNames")
        prefs.set([code:clock],forKey:"usbNameVersions")
      }
      defer { prefs.removeObject(forKey:"usbNames"); prefs.removeObject(forKey:"usbNameVersions") }
      set("Desk ⚡",1800000000000)
      precondition(ledger.pendingProducts == 1 && helper(filename))
      try await ledger.run(folder,local)
      precondition(folder.files[filename] == Data("usb:04B4:F6E8:001800000000000:Desk ⚡".utf8))
      precondition(ledger.pendingProducts == 0)
      set("Legacy",0)
      folder.corrupt = true
      do { try await ledger.run(folder,local); preconditionFailure() } catch {}
      precondition(prefs.dictionary(forKey:"usbNames")?[code] as? String == "Legacy")
      folder.corrupt = false
      try await ledger.run(folder,local)
      precondition(prefs.dictionary(forKey:"usbNames")?[code] as? String == "Desk ⚡")
      set("",1800000000001)
      try await ledger.run(folder,local)
      _ = try await ledger.cleanup(folder)
      precondition(folder.files.count == 1)
      set("Offline",1800000000000)
      try await ledger.run(folder,local)
      precondition(prefs.dictionary(forKey:"usbNames")?[code] == nil && ledger.pendingProducts == 0)
      precondition(folder.writes == 2)
      print("PASS • shared Android USB alias fixture, integrity, reset and offline conflict after cleanup")
    }
    do {
      let folder = FolderMock(), local = LocalMock(), fresh = LocalMock()
      let ledger = SyncLedger("retained",prefs:prefs)
      var first = Session(), next = Session()
      first.isLive = true
      next.isLive = true
      let port = Port(volts:5,amps:1)
      for i in 0...3610 {
        let row = Sample(time:Date(timeIntervalSince1970:1700000000+Double(i)),one:port,two:port,elapsed:Double(i))
        if i < 3600 { first.add(row) }
        if i >= 3599 { next.add(row) }
      }
      try await local.install(first)
      try await local.install(next)
      local.setTitle("iniu 5k watch",first.id)
      try await ledger.run(folder,local)
      let id = first.id.uuidString.lowercased()
      folder.files["cuktech-v1-"+id+".deleted"] = Data("Cuktech deletion v1 \(id)".utf8)
      try await ledger.run(folder,local)
      precondition(local.title(next.id) == "iniu 5k watch" && local.items[first.id] == nil)
      try await SyncLedger("fresh",prefs:prefs).run(folder,fresh)
      precondition(fresh.title(next.id) == "iniu 5k watch" && fresh.items.count == 1)
      print("PASS • verified remote deletion retains inherited name on a fresh replica")
    }
    do {
      let folder = FolderMock(), local = LocalMock(), fresh = LocalMock()
      let ledger = SyncLedger("gap",prefs:prefs)
      let port = Port(volts:5,amps:1)
      var ids = [UUID]()
      for range in [0...3599,3599...7198,7198...7220] {
        var part = Session()
        part.isLive = true
        for i in range {
          part.add(Sample(time:Date(timeIntervalSince1970:1700000000+Double(i)),one:port,two:port,elapsed:Double(i)))
        }
        try await local.install(part)
        ids.append(part.id)
      }
      local.setTitle("Watch",ids[0])
      try await ledger.run(folder,local)
      let id = ids[1].uuidString.lowercased()
      folder.files["cuktech-v1-"+id+".deleted"] = Data("Cuktech deletion v1 \(id)".utf8)
      try await ledger.run(folder,local)
      precondition(local.ordinals[ids[0]] == 1 && local.ordinals[ids[2]] == 3)
      precondition(folder.files.keys.filter { $0.hasSuffix(".part") }.count == 2)
      let writes = folder.writes
      try await SyncLedger("gapFresh",prefs:prefs).run(folder,fresh)
      precondition(fresh.ordinals == [ids[0]:1,ids[2]:3] && fresh.title(ids[2]) == "Watch")
      precondition(fresh.items.count == 2 && folder.writes == writes)
      print("PASS • gap ordinals survive verified deletion and fresh sync")
    }
    let x = SyncLedger("a", prefs: prefs)
    let y = SyncLedger("b", prefs: prefs)
    do {
      let test = LocalMock(), folder = FolderMock()
      let ledger = SyncLedger("segments",prefs:prefs)
      try await test.install(s)
      let header = test.history[0]
      test.active = true
      try await ledger.run(folder,test)
      precondition(folder.writes == 0 && ledger.pending(header))
      var progress = [UUID?]()
      try await ledger.run(folder,test,sealed:[s.id]) { progress.append($0) }
      precondition(progress == [s.id,nil] && folder.writes == 1 && !ledger.pending(header))
      precondition(y.pending(header))
      test.active = false
      ledger.renamed(s.id.uuidString.lowercased())
      precondition(ledger.pending(header))
      try await ledger.run(folder,test)
      precondition(!ledger.pending(header))
      let id = header.id.uuidString.lowercased()
      let name = folder.files.keys.first { $0.hasSuffix(".bin") }!
      precondition(ledger.syncedFilename(header) == name && y.syncedFilename(header) == nil)
      ledger.renamed(id)
      precondition(ledger.syncedFilename(header) == name)
      ledger.save("key." + id, name.replacingOccurrences(of: id, with: UUID().uuidString.lowercased()))
      precondition(ledger.syncedFilename(header) == nil)
      ledger.save("key." + id, name)
      ledger.save("revision." + id, UUID().uuidString)
      precondition(ledger.syncedFilename(header) == nil)
      print("PASS • copy filename checks recording, destination and revision independently of title")
      print("PASS • locked and completed segments, upload status, title clearing and destination isolation")
    }
    do {
      let local = LocalMock(), folder = FolderMock(), other = LocalMock()
      let ledger = SyncLedger("inline",prefs:prefs)
      let id = s.id.uuidString.lowercased()
      try await local.install(s)
      let upload = SyncProgress()
      try await ledger.run(folder,local,report:upload)
      precondition(upload.counts == SyncCounts(uploads:1))
      var events = [UUID?]()
      try await ledger.run(folder,local) { events.append($0) }
      precondition(events == [nil])
      local.setTitle("First",s.id)
      ledger.renamed(id)
      folder.duringTitleUpload = {
        local.setTitle("Second",s.id)
        ledger.renamed(id)
      }
      try await ledger.run(folder,local)
      precondition(ledger.pending(local.history[0]))
      folder.duringTitleUpload = nil
      try await ledger.run(folder,local)
      let download = SyncProgress()
      try await SyncLedger("recipient",prefs:prefs).run(folder,other,report:download)
      precondition(download.counts == SyncCounts(downloads:1,names:1))
      let journal = SyncJournal("sample",prefs:prefs)
      for _ in 0..<55 {
        _ = journal.append(start:Date(),automatic:false,counts:download.counts,issue:nil)
      }
      precondition(journal.read().count == 50 && SyncJournal("different",prefs:prefs).read().isEmpty)
      for _ in 0..<3 { _ = journal.append(start:Date(),automatic:true,counts:SyncCounts(),issue:nil) }
      precondition(journal.read().filter { $0.automatic }.count == 1)
      let partial = journal.append(start:Date(),automatic:false,counts:upload.counts,issue:.network)
      precondition(partial.first!.result.hasPrefix("Partial"))
      journal.clear()
      precondition(journal.read().isEmpty)
      print("PASS • verified transfer counts, bounded per-destination sync history, partial results and clear")
      precondition(other.title(s.id) == "Second" && !ledger.pending(local.history[0]))
      other.setTitle("",s.id)
      let recipient = SyncLedger("recipient",prefs:prefs)
      recipient.renamed(id)
      try await recipient.run(folder,other)
      try await ledger.run(folder,local)
      precondition(local.title(s.id).isEmpty)
      precondition(local.history[0].displayTitle([:]) == other.history[0].displayTitle([:]))
      print("PASS • synced title clear restores the same automatic title on both replicas")
      print("PASS • unchanged sync skips transfer badges and a concurrent rename survives upload")
    }
    try await a.install(s)
    a.active = true
    a.setTitle("iPad ⚡", s.id)
    x.renamed(s.id.uuidString.lowercased())
    precondition(a.title(s.id) == "iPad ⚡" && x.pending(a.history[0]))
    try await x.run(remote, a)
    precondition(remote.files.isEmpty)
    a.active = false
    try await x.run(remote, a)
    try await x.run(remote, a)
    precondition(remote.writes == 2)
    remote.corrupt = true
    do {
      try await y.run(remote, b)
      fatalError()
    } catch { precondition(b.history.isEmpty) }
    remote.corrupt = false
    try await y.run(remote, b)
    precondition(b.title(s.id) == "iPad ⚡" && b.items[s.id]?.wattHours == s.wattHours)
    let id = s.id.uuidString.lowercased()
    b.setTitle("New", s.id)
    y.renamed(id)
    try await y.run(remote, b)
    try await x.run(remote, a)
    precondition(a.title(s.id) == "New" && remote.writes == 3)
    do {
      let folder = FolderMock()
      folder.files = remote.files
      let versions = folder.files.keys.filter { $0.hasSuffix(".name") }.sorted()
      precondition(versions.count == 2)
      let newest = folder.files[versions[1]]!
      folder.files[versions[1]] = Data()
      do {
        _ = try await x.cleanup(folder)
        fatalError("Corrupt winner must stop cleanup")
      } catch { precondition(folder.files[versions[0]] != nil) }
      folder.files[versions[1]] = newest
      folder.files["unrelated.name"] = Data()
      let report = try await x.cleanup(folder)
      precondition(report.titles == 1 && report.saved == remote.files[versions[0]]!.count)
      precondition(folder.files[versions[1]] == newest && folder.files[versions[0]] == nil)
      precondition(folder.files["unrelated.name"] != nil && folder.files.count == 3)
      let again = try await x.cleanup(folder)
      precondition(again.saved == 0 && again.titles == 0)
    }
    x.save("delete." + id, "pending")
    try await a.erase(s.id)
    try await x.run(remote, a, now: 100)
    precondition(remote.files.keys.first?.hasSuffix(".deleted") == true && remote.files.count == 1)
    do {
      let folder = FolderMock(), offline = LocalMock()
      let manual = SyncLedger("manual",prefs:prefs)
      try await offline.install(s)
      folder.files = remote.files
      folder.corruptIndexes = true
      do {
        _ = try await manual.cleanup(folder)
        fatalError("Failed readback must preserve the marker")
      } catch { precondition(folder.files.keys.contains { $0.hasSuffix(".deleted") }) }
      folder.corruptIndexes = false
      let extra = Data(("Cuktech deletions v1\n" + UUID().uuidString.lowercased() + "\n").utf8)
      folder.files["cuktech-deletions-v1-" + extra.fingerprint + ".idx"] = extra
      let before = folder.files.values.reduce(0) { $0 + $1.count }
      let report = try await manual.cleanup(folder)
      precondition(report.markers == 1 && report.indexes == 2 && folder.files.count == 1)
      precondition(report.saved == before - folder.files.values.first!.count)
      try await SyncLedger("offline",prefs:prefs).run(folder,offline)
      precondition(offline.history.isEmpty && folder.files.count == 1)
      print("PASS • manual cleanup, name integrity, index retry, counts and offline recovery")
    }
    try await x.run(remote, a, now: 604900)
    precondition(remote.files.keys.first?.hasSuffix(".idx") == true && remote.files.count == 1)
    try await y.run(remote, b)
    precondition(b.history.isEmpty && remote.files.count == 1)
    print(
      "PASS • Android wire format, locked recording, integrity, second client, rename, deletion and offline recovery"
    )
  }
}
