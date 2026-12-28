import Foundation

precondition(recordingDuration(0) == "0s")
precondition(recordingDuration(45.9) == "45s")
precondition(recordingDuration(87.3) == "1m27s")
precondition(recordingDuration(187) == "3m07s")
precondition(recordingDuration(3601) == "1h00m01s")
precondition(recordingDuration(5450) == "1h30m50s")
precondition(recordingTime(0) == "00:00")
precondition(recordingTime(3599.99) == "59:59")
precondition(recordingTime(3601) == "1:00:01")
let advert = Data([0x10, 0x59, 0xcf, 0x76, 0, 1, 2, 3, 4, 5, 6])
let b = Beacon(advert)!
precondition(b.matches && b.version == 5 && b.registered && b.auth == "Standard")
for i in 0..<advert.count { precondition(Beacon(advert.prefix(i)) == nil) }
precondition(Beacon(Data([0, 0x59, 0xcf, 0x75, 0]))?.matches == false)
let fw = Data(
  [0x32, 0x2E, 0x31, 0x2E, 0x31, 0x5F, 0x30, 0x30, 0x31, 0x36] + Array(repeating: 0, count: 10))
precondition(firmwareText(fw) == "2.1.1_0016")
precondition(firmwareText(Data([0, 1])) == nil && firmwareText(Data([0xff])) == nil)
let v2: [UInt8] = [15, 32, 1, 0, 3, 1, 2, 6, 0, 0, 0, 2, 160, 65, 66]
let result = SpecFrame(v2)!.properties()!.first!
precondition(result.string == "AB" && result.key == Property(2, 6))
let v1: [UInt8] = [13, 16, 1, 0, 3, 1, 2, 2, 0, 0, 1, 16, 50]
precondition(SpecFrame(v1)?.properties()?.first?.bytes == [50])
precondition(SpecFrame([10, 16, 1, 0, 3, 1, 2, 2, 1, 0])?.properties()?.first?.status == 1)
for i in 0..<v2.count { precondition(SpecFrame(Array(v2.prefix(i))) == nil) }
var broken = v2
broken[11] = 10
precondition(SpecFrame(broken)?.properties() == nil)
precondition(Property.readable.count == 18 && Controls().properties.count == 10)
precondition(Set(Controls().properties.keys).isSubset(of: Set(Property.readable)))
var session = Session()
let start = Date(timeIntervalSince1970: 0)
for t in [0, 1, 2, 2, 60] {
  session.add(
    Sample(
      time: start.addingTimeInterval(Double(t)), one: Port(volts: 20, amps: 3),
      two: Port(volts: 10, amps: 3)))
}
precondition(abs(session.wattHours - 0.05) < 0.00000001)
precondition(session.samples.count == 4 && session.csv.split(separator: "\n").count == 5)
let saved = try JSONEncoder().encode(session)
let copy = try JSONDecoder().decode(Session.self, from: saved)
precondition(copy.csv == session.csv && copy.csv.contains("demo,1970"))
print(
  "PASS • MiBeacon, firmware, MIoT envelopes and property responses, controls, energy, history and CSV"
)
let syntheticProof: Bytes = [
  153, 147, 111, 28, 154, 10, 29, 205, 163, 115, 208, 20, 23, 44, 203, 244, 101, 100, 38, 141, 43,
  86, 192, 47, 14, 243, 236, 110, 173, 84, 67, 51,
]
let syntheticReply: Bytes = [
  110, 173, 139, 131, 81, 21, 161, 74, 121, 149, 116, 118, 197, 250, 198, 226, 149, 106, 137, 110,
  226, 57, 85, 179, 82, 24, 239, 212, 13, 104, 70, 49,
]
let incoming: Bytes = [0, 0, 175, 10, 189, 193, 98, 160, 83, 144, 176]
let outgoing: Bytes = [0, 0, 125, 119, 10, 189, 192, 75, 203, 128, 117]
let local = Bytes(0..<16)
let peer = Bytes(16..<32)
let tok = Bytes(0..<12)
func runLogin(_ token: Bytes) throws -> Login {
  var login = Login(token, nonce: local)
  let start = try login.begin()
  precondition(start == [0, 0, 0, 11, 1, 0])
  let frames = try login.process([0, 0, 1, 1])
  precondition(frames == [[1, 0] + local])
  _ = try login.process([0, 0, 1, 0])
  _ = try login.process([0, 0, 0, 13, 1, 0])
  _ = try login.process([1, 0] + peer)
  _ = try login.process([0, 0, 0, 12, 2, 0])
  _ = try login.process([1, 0] + syntheticProof.prefix(18))
  let response = try login.process([2, 0] + syntheticProof.suffix(14))
  precondition(response == [[0, 0, 1, 0], [0, 0, 0, 10, 2, 0]])
  let proof = try login.process([0, 0, 1, 1])
  precondition(proof.flatMap { $0.dropFirst(2) } == syntheticReply)
  _ = try login.process([0, 0, 1, 0])
  try login.accept([33, 0, 0, 0])
  return login
}
precondition((try? runLogin(Bytes(repeating: 42, count: 12))) == nil)
let flow = try runLogin(tok)
var link = SecureLink(flow.keys!)
let packet = try link.send([5, 32, 1, 0, 240])
precondition(packet == outgoing)
var altered = incoming
altered[3] ^= 1
precondition((try? link.read(altered)) == nil)
let valid = try link.read(incoming)
precondition(valid.opcode == 240)
precondition((try? link.read(incoming)) == nil)
precondition(hexToken("00112233445566778899aabb")?.count == 12 && hexToken("hello") == nil)
precondition(Sample.decodePower("54 14") == nil)
print(
  "PASS • independent HKDF/HMAC and CCM vectors, login state, invalid key, altered packets and replay"
)
func powerField(_ values: [Int]) -> String {
  var b: Bytes = [0]
  for n in values { b += [UInt8(n/256), UInt8(n%256)] }
  b += [0, b.reduce(UInt8(0), &+)]
  return b.map { String(format: "%02X", $0) }.joined()
}
for (v1,a1,v2,a2,w) in [(0,0,0,0,0.0),(20000,3000,0,0,60.0),
                         (0,0,9000,2000,18.0),(20000,3000,9000,2000,78.0)] {
  let hex = powerField([v1,a1,v2,a2])
  let event: Bytes = [33,32,1,0,4,1,2,12,0,22,160] + Array(hex.utf8)
  let field = SpecFrame(event)!.properties()!.first!
  precondition(field.key == Property(2,12) && field.string == hex)
  precondition(CablePower(hex)?.outputs(at: Date())?.total == w)
  precondition(CablePower(hex.lowercased())?.input?.watts == Double(v2*a2)/1e6)
  precondition(CablePower("1" + hex.dropFirst()) == nil)
  precondition(CablePower(String(hex.dropLast())) == nil)
}
precondition(CablePower(powerField([0,0,65535,0]))?.outputs(at: Date()) == nil)
precondition(CablePower(String(repeating: "g", count: 22)) == nil)
let tokenString = "0123456789abcdef01234567"
precondition(singleToken(Data((tokenString + "\n").utf8)) == tokenString)
for rejected in [tokenString + "\n" + tokenString, String(repeating: " ", count: 99) + tokenString,
                 tokenString + "1", "invalid", "", "{\"token\":\"" + tokenString + "\"}"] {
  precondition(singleToken(Data(rejected.utf8)) == nil)
}
print("PASS • four load states, power checksum and range, single-token import")
precondition(abs(copy.oneWh - 120.0/3600) < 0.000001 && abs(copy.twoWh - 60.0/3600) < 0.000001)
precondition(copy.wattHours == copy.oneWh + copy.twoWh)
precondition(!Property(2,11).allowed(1) && !Property.interval.allowed(4))
print("PASS • per-port energy integration, persistence and combined total")

var stream = SecureLink(flow.keys!)
func testMessage(_ n: Int) throws -> Bytes {
  let keys = flow.keys!
  return word(n) + (try PacketCipher(keys.device,keys.deviceIV,n).seal([5,32,1,0,240]))
}
_ = try stream.read(testMessage(75))
var forgery = try testMessage(250)
forgery[5] ^= 1
precondition((try? stream.read(forgery)) == nil)
_ = try stream.read(testMessage(12))
precondition(stream.reordered)
precondition((try? stream.read(testMessage(12))) == nil)
precondition((try? stream.read(testMessage(11))) == nil)
_ = try stream.read(testMessage(76))
precondition(!stream.reordered)
print("PASS • 64-counter replay window, duplicate and stale rejection, forged counters")

do {
  func packet(_ mask: UInt8, _ a: UInt8, _ b: UInt8) -> CablePower {
    var data: [UInt8] = [0,mask,0,a,b,78,32,15,160,0]
    data.append(data.reduce(0, &+))
    return CablePower(data.map { String(format:"%02X",$0) }.joined())!
  }
  let now = Date(), apple = "Apple 05AC:7522", pixel = "Google 18D1:4EE1"
  precondition(Accessory(raw: apple).name == "iPhone Duo" && Accessory(raw: pixel).name == "Google Pixel")
  var socket = Socket()
  socket.identify(apple,counter:1,now:now)
  socket.observe(packet(3,65,255),index:0,counter:2,now:now)
  precondition(socket.level == 65)
  socket.identify(pixel,counter:3,now:now)
  precondition(socket.level == nil && socket.id == pixel)
  socket.observe(packet(2,65,0),index:0,counter:4,now:now)
  socket.identify(apple,counter:3,now:now)
  precondition(socket.level == nil && socket.id == nil)
  precondition(packet(2,65,0).battery(1) == 0 && packet(2,65,255).battery(1) == nil)
  var rolling = RollingPower()
  for n in [8,10] {
    rolling.add(Sample(time:now,one:Port(volts:Double(n),amps:1),two:Port(volts:0,amps:0),input:Port(volts:10,amps:1)))
  }
  precondition(rolling.values(at:now)?.efficiency == 90 && rolling.values(at:now)?.loss == 1)
  precondition(rolling.values(at:now.addingTimeInterval(5)) == nil)
  print("PASS • swap, disconnect, battery boundaries and 5-second power averages")
}

do {
  var run = Session()
  let base = Date(timeIntervalSince1970: 1700000000)
  func at(_ seconds: Double, _ amps: Double) -> Sample {
    Sample(time:base.addingTimeInterval(seconds),one:Port(volts:20,amps:amps),two:Port(volts:0,amps:0))
  }
  for i in 0...3600 { run.add(at(Double(i) + (i%2 == 0 ? 0 : 0.25),3)) }
  precondition(abs(run.wattHours - 60) < 1e-9)
  run.add(at(3610,3))
  precondition(abs(run.wattHours - 60) < 1e-9)
  run.add(at(3615,0))
  precondition(abs(run.wattHours - 60 - 150.0/3600) < 1e-9)
  print("PASS • 60 W for an hour with jitter, skipped 10-second gap, 5-second ramp")
}

do {
  var run = Session()
  let a = "Apple 05AC:7522", b = "Google 18D1:4EE1"
  let input = Port(volts:20,amps:5)
  let x = Port(volts:20,amps:2,factor:1.1), y = Port(volts:10,amps:3)
  func row(_ t: Double, _ swapped: Bool, _ paired: Bool = true) -> Sample {
    Sample(time:Date(timeIntervalSince1970:1000-t),one:swapped ? y : x,two:swapped ? x : y,
           input:paired ? input : nil,elapsed:t,device1:swapped ? b : a,device2:swapped ? a : b)
  }
  for s in [row(0,false),row(1,false),row(4,true),row(5,true),row(15,true),row(16,true,false)] { run.add(s) }
  precondition(run.gaps == 2 && run.shortGaps == 1 && run.skipped == 10 && run.coverage == 18.75)
  precondition(run.paired == 5 && abs(run.efficiency! - 74) < 0.0001)
  precondition(abs(run.loss! * 3600 - 130) < 0.0001 && abs(run.inputWh * 3600 - 500) < 0.0001)
  precondition(abs(run.oneWh * 3600 - (44 + 111 + 60)) < 0.0001)
  precondition(abs(run.twoWh * 3600 - (30 + 111 + 88)) < 0.0001)
  precondition(run.csv.contains("estimated") && run.csv.contains("excluded") && !run.csv.contains("05AC"))
  let replay = try JSONDecoder().decode(Session.self,from:JSONEncoder().encode(run))
  precondition(replay.stats == run.stats && replay.wattHours == run.wattHours && replay.oneWh == run.oneWh && replay.twoWh == run.twoWh)
  run.samples.removeFirst()
  precondition(run.stats == replay.stats)
  print("PASS • wall-clock reversal, calibrated energy, coverage, paired loss, independent output totals, history and rolling window")
}

do {
  var recording = Session(), saved = Session(), other = Session()
  let records = [recording,saved,other]
  let all = Session.eligible(records,excluding:recording.id)
  precondition(all == [saved.id,other.id])
  let changed = all.intersection(Session.eligible(records,excluding:other.id))
  precondition(records.filter { !changed.contains($0.id) }.map(\.id) == [recording.id,other.id])
  precondition(Session.eligible(records,excluding:nil).count == 3)
  precondition(PlotScale.ceiling(26.2) == 30 && PlotScale.ceiling(0) == 5)
  for w in stride(from:0.0,through:320.0,by:0.1) { precondition(PlotScale.ceiling(w) > w) }
  let port = Port(volts:10,amps:1)
  let start = Date()
  for seconds in [0,1,11,12] {
    recording.add(Sample(time:start.addingTimeInterval(Double(seconds)),one:port,two:port,device1:"Apple 05AC:7522",device2:"Google 18D1:4EE1"))
  }
  precondition(PlotPoint.points(recording.samples).map(\.segment) == [0,0,1,1])
  precondition(PlotScale.nearest(recording.samples,start.addingTimeInterval(6)) == nil)
  precondition(PlotScale.nearest(recording.samples,start.addingTimeInterval(0.9))?.time == start.addingTimeInterval(1))
  precondition(recording.devices(["18D1:4EE1":"My Pixel"]) == ["iPhone Duo","My Pixel"])
  precondition(other.devices([:]) == ["Unidentified device"])
  let replay = try JSONDecoder().decode(Session.self,from:JSONEncoder().encode(recording))
  precondition(replay.devices([:]) == recording.devices([:]))
  print("PASS • batch selection, changing active recording, saved device aliases, chart gaps, hover and dynamic scale")
}

do {
  var log = Session()
  let base = Date(timeIntervalSince1970:100)
  let original = try JSONSerialization.jsonObject(with:JSONEncoder().encode(log)) as! [String:Any]
  let legacy = try JSONSerialization.data(withJSONObject:original.filter { $0.key != "signals" })
  let previous = try JSONDecoder().decode(Session.self,from:legacy)
  precondition(previous.signals.isEmpty)
  for t in 0...120 {
    let now = base.addingTimeInterval(Double(t))
    log.add(Sample(time:now,one:Port(volts:12,amps:2),two:Port(volts:5,amps:1)))
    if t%5 == 0 { log.signals.append(SignalSample(time:now,dbm:-60+t%9)) }
  }
  let restored = try JSONDecoder().decode(Session.self,from:JSONEncoder().encode(log))
  let watts = GraphWindow(restored,.power,seconds:60)
  let wh = GraphWindow(restored,.energy,seconds:60)
  let volts = GraphWindow(restored,.voltage,seconds:300)
  let amps = GraphWindow(restored,.current,seconds:900)
  for plot in [watts,volts,amps,GraphWindow(restored,.power,seconds:10)] {
    let ticks = plot.timeTicks
    precondition(ticks.count == 5 && ticks.first == plot.start && ticks.last == plot.end)
    precondition(ticks[2].timeIntervalSince(plot.start) == plot.end.timeIntervalSince(plot.start) / 2)
  }
  let emptyPlot = GraphWindow(Session(window:true),.power,seconds:0)
  precondition(emptyPlot.timeTicks == [emptyPlot.start,emptyPlot.end])
  print("PASS • graph axis endpoints, midpoint and short All range")
  let dbm = GraphWindow(restored,.signal,seconds:60)
  precondition(watts.rows.count == 61 && watts.rows.last?.one == 24 && watts.rows.last?.two == 5)
  precondition(abs(wh.rows.first!.one - 0.4) < 1e-10 && wh.rows.last?.two == log.twoWh)
  precondition(wh.rows.last?.one == log.oneWh && wh.bounds.upperBound >= log.oneWh)
  precondition(volts.rows.last?.one == 12 && amps.rows.last?.two == 1)
  precondition(dbm.rows.count == 13 && dbm.bounds.upperBound < 0 && dbm.bounds.lowerBound <= -60)
  precondition(dbm.nearest(dbm.end)?.one == -57 && dbm.rows.first?.two == nil)
  precondition(restored.csv.contains("out1_Wh,out2_Wh"))
  print("PASS • five graph modes, range-independent Wh, dBm scaling, hover and legacy recordings")
}

do {
  let port = Port(volts: 10, amps: 1)
  let start = Date(timeIntervalSince1970: 1_700_000_000)
  var segment = Session()
  segment.isLive = true
  var history = [Session]()
  for i in 0...7500 {
    let sample = Sample(time:start.addingTimeInterval(Double(i)),one:port,two:port,
                        input:port,elapsed:Double(i),battery1:65,battery2:0)
    segment.add(sample)
    if segment.samples.count == 3600 {
      history.append(segment)
      segment = Session()
      segment.isLive = true
      segment.add(sample)
    }
  }
  history.append(segment)
  let decoded = try JSONDecoder().decode([Session].self,from:JSONEncoder().encode(history))
  let headers = decoded.map { SessionHeader($0,bytes:0) }
  precondition(SessionHeader.gapNumbers(headers,removing:[headers[1].id]) == [headers[0].id:1,headers[2].id:3])
  precondition(SessionHeader.gapNumbers(headers,removing:[headers[0].id]).isEmpty)
  precondition(SessionHeader.gapNumbers(headers,removing:[headers[2].id]).isEmpty)
  let chain = SessionHeader.parts(headers.reversed())
  let numbers = chain.mapValues { $0.number }
  let suite = "part-titles-" + UUID().uuidString
  let prefs = UserDefaults(suiteName:suite)!
  defer { prefs.removePersistentDomain(forName:suite) }
  let titles = RecordingNames(defaults:prefs)
  func label(_ index:Int) -> String {
    let id = headers[index].id
    return chain[id]!.title(id,titles,aliases:[:],fallback:"2.86 W charging session")
  }
  precondition(label(1) == "Part 2 · " + headers[0].displayTitle([:]))
  titles.set("iniu 5k watch",for:headers[0].id)
  precondition(label(1) == "Part 2 · iniu 5k watch")
  func retained(_ removed:Set<UUID>) -> [UUID:String] {
    SessionHeader.retainedTitles(headers,removing:removed,aliases:[:],name:titles.name)
  }
  precondition(retained([headers[0].id]) == [headers[1].id:"iniu 5k watch"])
  precondition(retained([headers[0].id,headers[1].id]) == [headers[2].id:"iniu 5k watch"])
  precondition(retained(Set(headers.map { $0.id })).isEmpty)
  titles.set("Custom",for:headers[1].id)
  precondition(retained([headers[0].id]) == [headers[2].id:"iniu 5k watch"])
  titles.set("Updated",for:headers[0].id)
  precondition(label(1) == "Part 2 · Custom" && label(2) == "Part 3 · Updated")
  titles.set("",for:headers[1].id)
  precondition(label(1) == "Part 2 · Updated" && titles.name(headers[2].id) == nil)
  precondition(numbers == [decoded[0].id:1, decoded[1].id:2, decoded[2].id:3])
  precondition(SessionHeader.parts([headers[0],headers[2]]).isEmpty)
  var tail = Session()
  tail.isLive = true
  for i in 7198...7200 {
    tail.add(Sample(time:start.addingTimeInterval(Double(i)+0.0002),one:port,two:port,elapsed:Double(i)))
  }
  precondition(SessionHeader.parts([headers[1], SessionHeader(tail,bytes:0)])[tail.id]?.number == 2)
  var copy = decoded[1]
  copy.id = UUID()
  copy.trimmedCopy = true
  precondition(SessionHeader.parts(headers + [SessionHeader(copy,bytes:0)]).mapValues { $0.number } == numbers)
  copy.trimmedCopy = false
  precondition(SessionHeader.parts(headers + [SessionHeader(copy,bytes:0)]).isEmpty)
  var restored = Session.restored(decoded)!
  precondition(restored.sampleCount == 7501 && restored.samples.count == 3600)
  precondition(abs(restored.wattHours - 20*7500.0/3600) < 1e-8 && restored.coverage == 100)
  precondition(Session.restored([decoded[0],decoded[2]]) == nil)
  let total = restored.wattHours
  restored.add(Sample(time:start.addingTimeInterval(7501),one:port,two:port,elapsed:7501,battery1:100,interrupted:true))
  precondition(restored.wattHours == total && restored.skipped == 1 && restored.gaps == 1)
  precondition(PlotPoint.points(restored.samples).last?.segment == 1)
  let csv = restored.exportCSV(live:true)
  precondition(csv.contains("out1_battery_pct,out2_battery_pct") && csv.contains(",65,0\n"))
  precondition(csv.hasSuffix(",100,\n") && csv.contains(",excluded,"))
  let inside = CGPoint(x:50,y:80), outside = CGPoint(x:50,y:140)
  func zooms(_ pointer:CGPoint,_ event:CGPoint,_ dx:CGFloat = 0) -> Bool {
    LiveZoom.accepts(pointer:pointer,location:event,card:CGRect(x:10,y:20,width:90,height:90),
                     viewport:CGRect(x:0,y:50,width:200,height:200),dx:dx,dy:-2)
  }
  precondition(zooms(inside,inside))
  precondition(!zooms(outside,inside) && !zooms(inside,outside))
  let clipped = CGPoint(x:50,y:30)
  precondition(!zooms(clipped,clipped) && !zooms(inside,inside,3))
  precondition(LiveZoom.adjust(60,steps:100) == 10 && LiveZoom.adjust(60,steps:-100) == 3600)
  precondition(GraphWindow(restored,.energy,seconds:10).rows.last?.one == restored.oneWh)
  print("PASS • two-hour recovery, shared boundaries, excluded reconnects, battery CSV and zoom")
}

do {
  let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
  try FileManager.default.createDirectory(at:root,withIntermediateDirectories:true)
  defer { try? FileManager.default.removeItem(at:root) }
  let store = SessionStore(root:root)
  let archive = root.appendingPathComponent("Sessions.json")
  let backupData = Data("[]".utf8)
  try backupData.write(to:archive)
  do { _ = try store.prepare(); preconditionFailure() }
  catch { precondition(error.localizedDescription.contains("0.26.9")) }
  precondition(!FileManager.default.fileExists(atPath:root.appendingPathComponent("Recordings-v1").path))
  let untouched = try Data(contentsOf:archive)
  precondition(untouched == backupData)
  try FileManager.default.removeItem(at:archive)
  let empty = try store.prepare()
  precondition(empty.isEmpty)
  var recording = Session()
  recording.isLive = true
  let port = Port(volts:10,amps:1)
  let device = "Apple 05AC:7122"
  var ring = SampleBuffer<Int>(limit:65)
  for i in 0..<1200 {
    ring.append(i)
    recording.add(Sample(time:Date(timeIntervalSince1970:Double(i)),one:i == 51 ? Port(volts:20,amps:3) : port,two:port,elapsed:Double(i),device1:device,battery1:18,interrupted:i == 300))
  }
  precondition(Array(ring) == Array(1135..<1200))
  let original = try JSONEncoder().encode([recording])
  _ = try store.save(recording)
  try backupData.write(to:archive)
  let headers = try store.prepare()
  let backup = try Data(contentsOf:archive)
  precondition(backup == backupData && headers.count == 1 && headers[0].previewVersion == 2 && headers[0].preview.count <= 577)
  precondition(headers[0].title([:]) == "iPad Mini A20 Pro" && headers[0].title(["05AC:7122":"Tablet"]) == "Tablet")
  precondition(headers[0].preview.contains { $0.one.watts == 60 })
  precondition(headers[0].preview.filter { $0.interrupted == true }.count == 1)
  // Simulate a v1 header whose uniform selection missed the spike.
  let encoded = try PropertyListEncoder().encode(headers[0])
  var old = try PropertyListSerialization.propertyList(from:encoded,format:nil) as! [String:Any]
  old.removeValue(forKey:"powerTitle")
  let legacy = try PropertyListDecoder().decode(SessionHeader.self, from:
    PropertyListSerialization.data(fromPropertyList:old,format:.binary,options:0))
  let titleCache = PreviewCache(directory:root.appendingPathComponent("title-cache"))
  let updated = try titleCache.refreshed(legacy) { recording }
  precondition(updated.revision == legacy.revision && updated.powerTitle == "70 W charging session")
  let reused = try titleCache.refreshed(legacy) { fatalError("legacy title decoded twice") }
  precondition(reused.title([:]) == "iPad Mini A20 Pro")
  try titleCache.clear()
  old.removeValue(forKey:"previewVersion")
  old["preview"] = []
  let data = try PropertyListSerialization.data(fromPropertyList:old,format:.binary,options:0)
  var cached = try PropertyListDecoder().decode(SessionHeader.self,from:data)
  precondition(cached.previewVersion == nil)
  cached.refreshPreview(from:Session())
  precondition(cached.previewVersion == nil)
  let previews = PreviewCache(directory:root.appendingPathComponent("preview-cache"))
  _ = try previews.refreshed(cached) { recording }
  let hit = try previews.refreshed(cached) { fatalError("unexpected decode on cache hit") }
  precondition(hit.preview.contains { $0.one.watts == 60 })
  previews.prune(keeping:[cached])
  _ = try previews.refreshed(cached) { fatalError("pruned current preview") }
  previews.prune(keeping:[])
  precondition((try? FileManager.default.contentsOfDirectory(atPath:previews.directory.path)) == [])
  _ = try previews.refreshed(cached) { recording }
  try previews.clear()
  precondition(!FileManager.default.fileExists(atPath:previews.directory.path))
  let export = root.appendingPathComponent("power.csv")
  try Data("old".utf8).write(to:export)
  let cancelled = Progress.discreteProgress(totalUnitCount:1)
  cancelled.cancel()
  do {
    try recording.writeCSV(to:export,live:true,progress:cancelled)
    preconditionFailure("cancelled write committed")
  } catch is CancellationError {}
  let preservedCSV = try Data(contentsOf:export)
  precondition(preservedCSV == Data("old".utf8))
  let progress = Progress.discreteProgress(totalUnitCount:1)
  try recording.writeCSV(to:export,live:true,progress:progress)
  precondition(progress.isFinished && progress.completedUnitCount == recording.samples.count + 1)
  print("PASS • cancelled CSV preserves destination and completed export reports all rows")

  let results = RecordingResults()
  func key(_ match:Bool,_ locked:Set<UUID>) -> RecordingResults.Key {
    .init(query:"tablet",order:"Energy",port:1,starred:false,unsynced:false,active:headers[0].id,
          activeMatches:match,protected:locked,names:[:])
  }
  let locked:Set<UUID> = [headers[0].id]
  precondition(results.page(key(false,locked)) { [] }.rows.isEmpty)
  let active = results.page(key(true,locked)) { headers }
  precondition(active.rows.count == 1 && active.allowed.isEmpty)
  for _ in 0..<100 {
    _ = results.page(key(true,locked)) { fatalError("unnecessary re-sort") }
  }
  precondition(results.page(key(true,[])) { headers }.allowed == locked)
  results.invalidate()
  precondition(results.page(key(true,[])) { [] }.rows.isEmpty)
  print("PASS • live updates reuse results and output, protection and history changes refresh membership")
  let streamed = try Data(contentsOf:export)
  precondition(streamed == Data(recording.exportCSV(live:true).utf8))
  var values = [Double](repeating:0,count:20)
  recording.graphRow(51,&values)
  precondition(values[4] == 60 && values[8] == 70 && values[9].isNaN && values[18] == 18)
  recording.graphRow(300,&values)
  precondition(values[12] == 300 && values[13] == 1 && values[19].isNaN)
  cached.refreshPreview(from:recording)
  precondition(cached.previewVersion == 2 && cached.revision == headers[0].revision)
  precondition(cached.preview.contains { $0.one.watts == 60 })
  let saved = try store.load(recording.id)
  precondition(saved.exportCSV(live:true) == recording.exportCSV(live:true))
  let plot = PlotCache().get(saved,.power,3600)
  precondition(plot.2.count < plot.1.rows.count && plot.2.contains { $0.one == 60 })
  precondition(plot.2.contains { $0.segment == 1 } && plot.1.nearest(saved.samples[53].time)?.time == saved.samples[53].time)
  let file = root.appendingPathComponent("Recordings-v1/"+recording.id.uuidString+".ctz")
  let packed = try Data(contentsOf:file)
  precondition(packed.count < original.count)
  _ = try store.save(Session())
  let unchanged = try Data(contentsOf:file)
  precondition(unchanged == packed)
  try packed.dropLast(20).write(to:file)
  let summaries = try store.prepare()
  precondition(summaries.count == 2)
  do { _ = try store.load(recording.id); preconditionFailure() } catch {}
  try store.delete(recording.id)
  let remaining = try store.prepare()
  precondition(remaining.count == 1)
  print("PASS • clean install, archive protection, preview, compressed CSV parity, aliases, chart and ring •",original.count,packed.count)
}

do {
  let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
  defer { try? FileManager.default.removeItem(at:root) }
  let store = SessionStore(root:root)
  _ = try store.prepare()
  func part(_ start:Int,_ end:Int) -> Session {
    var rec = Session()
    rec.isLive = true
    let port = Port(volts:10,amps:1)
    for i in start...end {
      rec.add(Sample(time:Date(timeIntervalSince1970:Double(i)),one:port,two:port,input:port,elapsed:Double(i-start),device1:"Apple 05AC:7122",battery1:18))
    }
    rec.signals.append(SignalSample(time:rec.samples[0].time,dbm:-54))
    return rec
  }
  let a = part(0,2200), b = part(2200,3700), c = part(3701,3702)
  for rec in [a,b,c] { _ = try store.save(rec) }
  let combined = try Session.merge([c,b,a])
  precondition(combined.sampleCount == 3703 && combined.paired == 3701 && combined.skipped == 1)
  precondition(abs(combined.wattHours-a.wattHours-b.wattHours-c.wattHours)<1e-9)
  precondition(combined.samples[3701].interrupted == true && combined.signals.last?.interrupted == true)
  precondition(combined.exportCSV(live:true).contains(",excluded,"))
  precondition((try? Session.merge([a,part(10,20)])) == nil)
  precondition((try? Session.merge([a,a])) == nil)
  var demo = c
  demo.isLive = false
  precondition((try? Session.merge([a,demo])) == nil)
  let compact = try Session.merge([c,b,a],removeGaps:true)
  precondition(compact.intervals == 3701 && compact.duration == 3701 && compact.coverage == 100 && compact.skipped == 0)
  precondition(compact.wattHours == combined.wattHours && compact.samples.map{$0.time} == combined.samples.map{$0.time})
  precondition(compact.samples[3701].interrupted == true && compact.exportCSV(live:true).contains(",excluded,"))
  let restored = try JSONDecoder().decode(Session.self,from:JSONEncoder().encode(compact))
  precondition(restored.sampleCount == 3703 && restored.duration == 3701 && restored.wattHours == compact.wattHours)
  let nested = try Session.merge([restored,part(4000,4010)],removeGaps:true)
  precondition(nested.duration == 3711)
  let preserved = try Session.merge([combined,part(4000,4010)],removeGaps:true)
  precondition(preserved.duration == 3712)
  let header = try store.save(combined)
  let stored = try store.load(header.id)
  let history = try store.prepare()
  precondition(header.merged == true && stored.merged == true && history.count == 4)
  precondition(stored.sampleCount == 3703 && stored.signals.count == 3 && stored.wattHours == combined.wattHours)
  print("PASS • chronological merge, boundary deduplication, overlap rejection, short gap, CSV and independent storage")
}

precondition(historyRanges(60) == [0])
precondition(historyRanges(301) == [60,300,0])
precondition(historyRanges(2700) == [60,300,900,0])

do {
  let policy = IdlePolicy()
  var gate = IdleGate()
  var kept = Session()
  let base = Date()
  func point(_ i:Int,_ watts:Double) -> Sample {
    Sample(time:base.addingTimeInterval(Double(i)),one:Port(volts:0,amps:0),two:Port(volts:1,amps:watts),elapsed:Double(i))
  }
  for t in 0...250 {
    let powered = (50...65).contains(t) || (100...110).contains(t)
    let (event, batch) = gate.accept(point(t,powered ? 10 : 0),policy)
    for row in batch { kept.add(row) }
    if t == 52 { precondition(!gate.active && kept.samples.isEmpty) }
    if t == 53 { precondition(event == .start && kept.samples.first?.elapsed == 45) }
    if t == 231 { precondition(event == .finish && !gate.active) }
  }
  precondition(kept.sampleCount == 71 && kept.samples.last?.elapsed == 115)
  for i in 251...254 { _ = gate.accept(point(i,1),policy) }
  precondition(gate.active)
  _ = gate.accept(point(255,0),policy)
  _ = gate.accept(point(700,0),policy)
  precondition(gate.active && gate.remaining == 120)
  print("PASS • delayed start, buffers, short pause, timeout, restart and signal loss")
}

do {
  let timeout = ActivitySetting.timeout
  precondition(timeout.parse("1:35") == 95 && timeout.parse("3600") == 3600)
  for invalid in ["0","1:60","-2","3.5","3601","1:3","","99999999999999999999"] {
    precondition(timeout.parse(invalid) == nil)
  }
  precondition(ActivitySetting.threshold.parse("0,075") == 0.075)
  precondition(ActivitySetting.threshold.parse("NaN") == nil)
  let name = "custom-times." + UUID().uuidString
  let prefs = UserDefaults(suiteName:name)!
  defer { prefs.removePersistentDomain(forName:name) }
  prefs.set(7.0,forKey:"idleConfirmation")
  prefs.set(19.0,forKey:"idleTimeout")
  prefs.set(8.0,forKey:"idleBefore")
  prefs.set(6.0,forKey:"idleAfter")
  let policy = IdlePolicy.read(prefs)
  var gate = IdleGate(), saved = Session()
  for t in 0...50 {
    let point = Sample(time:Date(timeIntervalSince1970:Double(t)),one:Port(volts:1,amps:(12...25).contains(t) ? 1 : 0),two:Port(volts:0,amps:0),elapsed:Double(t))
    let (event,batch) = gate.accept(point,policy)
    for row in batch { saved.add(row) }
    if t == 18 { precondition(!gate.active) }
    if t == 19 { precondition(event == .start) }
    if t == 45 { precondition(event == .finish) }
  }
  precondition(saved.samples.first?.elapsed == 4 && saved.samples.last?.elapsed == 31)
  var instant = IdleGate()
  precondition(instant.accept(Sample.example(Date(),0),IdlePolicy(confirmation:0)).0 == .start)
  print("PASS • custom duration input, persisted preferences, start, stop and buffer timing")
}

do {
  let suite = UUID().uuidString
  let defaults = UserDefaults(suiteName:suite)!
  defer { defaults.removePersistentDomain(forName:suite) }
  let names = RecordingNames(defaults:defaults)
  let id = UUID()
  names.set("  Overnight / 1  ",for:id)
  let restored = RecordingNames(defaults:UserDefaults(suiteName:suite)!)
  precondition(restored.name(id) == "Overnight / 1" && restored.name(UUID()) == nil)
  names.set("  ",for:id)
  precondition(names.name(id) == nil)
  for (hour,label) in [(0,"12:07 AM"),(12,"12:07 PM"),(23,"11:07 PM")] {
    let date = Calendar.current.date(from:DateComponents(year:2026,month:1,day:1,hour:hour,minute:7))!
    precondition(SessionHeader.recordingDate.string(from:date).hasSuffix(label))
  }
  print("PASS • saved recording names, reset and 12-hour timestamps")
}

do {
  let origin = Date(timeIntervalSince1970: 1700000000)
  var live = Session(window:true)
  for i in 0..<30000 {
    let t = origin.addingTimeInterval(Double(i))
    var row = Sample.example(t,i)
    row.interrupted = i == 123
    live.add(row)
    live.signals.append(SignalSample(time:t,dbm:-50,interrupted:i == 123))
  }
  for kind in GraphKind.allCases {
    let plot = GraphWindow(live,kind,seconds:0)
    precondition(plot.start == origin && plot.rows.first?.time == origin)
    precondition(plot.rows.count <= 5648 && plot.rows.last?.segment == 1)
    precondition(plot.rows.last?.time == live.samples.last?.time)
    precondition(GraphWindow(live,kind,seconds:60).rows.count == 61)
  }
  precondition(GraphWindow(live,.energy,seconds:0).rows.last?.one == live.oneWh)
  precondition(GraphWindow(Session(window:true),.power,seconds:0).rows.isEmpty)
  func item(_ offset: Double, _ merged: Bool) -> SessionHeader {
    var s = Session()
    s.merged = merged
    s.add(.example(origin.addingTimeInterval(offset),1))
    return SessionHeader(s,bytes:1)
  }
  let a = item(0,false), b = item(0.0002,true), c = item(1200,false), d = item(0,false)
  let expected = [c.id,b.id] + [a.id,d.id].sorted { $0.uuidString < $1.uuidString }
  precondition([d,c,b,a].sorted(by:SessionHeader.before).map(\.id) == expected)
  precondition(recordingTime(4296.7) == "1:11:36")
  print("PASS • chronological ties, duration and bounded 30,000-reading overview with gaps")
}

do {
  let examples = [
    "Apple 05AC:7519":"iPhone 17 Pro", "05AC:7518":"Apple 05AC:7518",
    "USB 04B4:F665":"Anker Prime 27K 250W", "291A:0001":"Anker MagGo 2 Pro 10K 25W",
    "USB 04B4:F6E8":"USB 04B4:F6E8", "291A:1340":"USB 291A:1340",
    "USB 291A:110A":"Anker Prime 26K 300W", "05AC:7122":"iPad Mini A20 Pro",
    "Apple 05AC:abcd":"Apple 05AC:ABCD", "04E8:5555":"Samsung 04E8:5555",
    "045E:1234":"Microsoft 045E:1234", "18D1:4444":"Google 18D1:4444",
    "":"Unidentified device"
  ]
  precondition(Accessory(raw:"Apple 05AC:7519").symbol == "iphone")
  for (raw,label) in examples { precondition(Accessory(raw:raw).name == label) }
  var rec = Session()
  rec.isLive = true
  precondition(rec.powerPreview().isEmpty)
  for i in 0..<10000 {
    let one = Port(volts:10,amps:i == 22 ? 3 : i == 23 ? 0 : 1)
    let two = Port(volts:5,amps:i == 27 ? 4 : i == 28 ? 0 : 1)
    rec.add(Sample(time:Date(timeIntervalSince1970:Double(i)),one:one,two:two,
                   elapsed:Double(i + (i >= 7000 ? 600 : 0)),device2:"USB 291A:110A",interrupted:i == 4500))
    if i == 0 { precondition(rec.powerPreview().isEmpty) }
  }
  let header = SessionHeader(rec,bytes:0)
  precondition(header.title([:]) == "Anker Prime 26K 300W")
  precondition(header.title(["291A:110A":"Charger"]) == "Charger")
  let p = header.preview
  precondition(p.count <= 577 && p.first?.elapsed == 0 && p.last?.elapsed == 10599)
  precondition(p.contains { $0.one.watts == 30 } && p.contains { $0.two.watts == 20 })
  precondition(p.contains { $0.one.watts == 0 } && p.contains { $0.two.watts == 0 })
  precondition(p.filter { $0.interrupted == true }.count == 2)
  precondition(zip(p,p.dropFirst()).allSatisfy { $1.interval(after:$0) > 0 })
  print("PASS • USB fallback IDs, aliases, two-port peaks, minima, elapsed time, gaps and legacy previews")
}

do {
  let (a,b,c,d,locked) = (UUID(),UUID(),UUID(),UUID(),UUID())
  let order = [a,b,c,d]
  var selection = RecordingSelection()
  func actions() -> (Bool,Bool) {
    RecordingSelection.bulkActions(selected:selection.ids.count, eligible:order.count)
  }
  precondition(RecordingSelection.bulkActions(selected:0, eligible:0) == (false,false))
  precondition(actions() == (true,false))
  selection.set(a, selected:true)
  precondition(actions() == (true,true))
  selection.extend(to:c, ordered:order)
  precondition(actions() == (true,true))
  selection.set(d, selected:true)
  precondition(actions() == (false,true))
  selection.set(c, selected:false)
  precondition(actions() == (true,true))
  selection.replace(with:[])
  precondition(actions() == (true,false))
  print("PASS • bulk actions for manual, range, full and cleared selections")
  selection.set(b, selected:true)
  selection.extend(to:d, ordered:order)
  precondition(selection.ids == [b,c,d])
  selection.replace(with:[])
  selection.extend(to:d, ordered:order)
  selection.extend(to:b, ordered:order)
  selection.extend(to:locked, ordered:order)
  precondition(selection.ids == [b,c,d])
  selection.retain([a,b,c])
  selection.extend(to:a, ordered:[a,b,c])
  precondition(selection.ids == [a,b,c])
  selection.set(b, selected:false)
  precondition(selection.ids == [a,c])
  selection.set(b, selected:false)
  selection.set(d, selected:true)
  selection.set(d, selected:true)
  precondition(selection.ids == [a,c,d])
  selection.set(a, selected:false)
  selection.extend(to:b, ordered:order)
  precondition(selection.ids == [b,c,d])
  print("PASS • forward and reverse selection, locked rows, anchor removal and deselection")
}

do {
  let controls = [CGRect(x:16,y:10,width:16,height:16), CGRect(x:18,y:48,width:12,height:22),
                  CGRect(x:770,y:16,width:40,height:24), CGRect(x:600,y:270,width:200,height:26)]
  func accepts(_ x:CGFloat,_ y:CGFloat,_ count:Int = 2, shift:Bool = false) -> Bool {
    RecordingClick.accepts(CGPoint(x:x,y:y),count:count,modified:shift,controls:controls)
  }
  for point in [(100,34), (150,55), (260,55), (445,55), (535,20), (10,8), (380,360)] {
    let x = CGFloat(point.0), y = CGFloat(point.1)
    precondition(!accepts(x,y,1) && accepts(x,y) && !accepts(x,y,3))
    precondition(!accepts(x,y,shift:true))
  }
  for control in controls { precondition(!accepts(control.midX,control.midY)) }
  print("PASS • recording double-click routing, control exclusions and Shift-click isolation")
}

precondition(recordingCountLabel(total:1, selected:0) == "1 recording")
precondition(recordingCountLabel(total:13, selected:0) == "13 recordings")
precondition(recordingCountLabel(total:13, selected:3) == "3 of 13 selected")
precondition(recordingCountLabel(total:13, selected:13) == "13 of 13 selected")
print("PASS • recording count and selection labels")

// Indexed windows must remain exact after a ring wrap or wall-clock correction.
do {
  var calls = 0
  var buffer = SampleBuffer<Date>(limit:3600, timestamp:{ calls += 1; return $0 })
  let origin = Date(timeIntervalSince1970:0)
  for i in 0..<7200 { buffer.append(origin.addingTimeInterval(Double(i))) }
  calls = 0
  let recent = buffer.window(from:origin+7140,through:origin+7199) { $0 }
  precondition(recent.count == 60 && calls <= 74)
  buffer.append(origin+7141)
  precondition(buffer.window(from:origin+7140,through:origin+7199) { $0 } == recent+[origin+7141])
  print("PASS • indexed live window work bound and clock rollback")
}

do {
  precondition(RecordingNames.change(from:"Watch",to:" Watch\n") == nil)
  precondition(RecordingNames.change(from:"Watch",to:"  \n") == "")
  precondition(RecordingNames.change(from:"Watch",to:"  Watch ⚡ ") == "Watch ⚡")
  let field = CGRect(x:50,y:15,width:225,height:22)
  precondition(!RecordingClick.accepts(CGPoint(x:100,y:24),count:2,modified:false,controls:[field]))
  precondition(RecordingClick.accepts(CGPoint(x:350,y:24),count:2,modified:false,controls:[field]))
  print("PASS • inline name normalization, automatic title restoration and editor click exclusion")
}

do {
  var idle = Session()
  let zero = Port(volts:0,amps:0)
  func reading(_ second:Double, _ watts:Double) -> Sample {
    Sample(time:Date(timeIntervalSince1970:second),one:Port(volts:1,amps:watts),two:zero)
  }
  idle.add(reading(0,0))
  let plot = GraphWindow(idle,.power,seconds:60)
  precondition(plot.displayBounds(waiting:true) == 0...5)
  precondition(plot.displayBounds(waiting:false) == plot.bounds)
  let energy = GraphWindow(idle,.energy,seconds:60)
  precondition(energy.displayBounds(waiting:true) == energy.bounds)
  idle.add(reading(1,32))
  precondition(GraphWindow(idle,.power,seconds:60).displayBounds(waiting:true).upperBound >= 32)
  idle.inputWh = 0.0004
  precondition(idle.displayEfficiency == nil && idle.efficiency == 0)
  idle.inputWh = 0.001
  precondition(idle.displayEfficiency == 0)
  print("PASS • waiting scale preserves peaks and efficiency respects displayed input precision")

  var sparse = Session()
  for i in [0,1,32400,32401] { sparse.add(reading(Double(i),5)) }
  let gaps = sparse.powerPreview().previewBreaks
  precondition(gaps.count == 1 && gaps[0].lowerBound > 0 && gaps[0].upperBound < 1)
  precondition(gaps[0].upperBound - gaps[0].lowerBound > 0.99)
  precondition([reading(0,5),reading(32401,5)].previewBreaks.isEmpty)
  var joined = reading(1,6)
  joined.interrupted = true
  precondition([reading(0,5),reading(1,5),joined,reading(2,6)].previewBreaks.isEmpty)
  print("PASS • nine-hour preview distinguishes interruptions, downsampling and compressed joins")
}


do {
  func generated(_ values: Double...) -> String {
    var summary = RecordingPower()
    for value in values { summary.accept(value) }
    return summary.title
  }
  precondition(generated(.nan,.infinity) == "Cuktech session")
  precondition(generated(0,0) == "Idle session")
  precondition(generated(3.5,2) == "3.50 W charging session")
  precondition(generated(9.999) == "10.00 W charging session")
  precondition(generated(10) == "10 W charging session")
  precondition(generated(26.5) == "27 W charging session")
  precondition(generated(0.001) == "0.00 W charging session")
  precondition(generated(-12.2,0) == "12 W session")
  precondition(generated(-12.2,3) == "12 W charging session")
  var session = Session()
  session.isLive = true
  let on = Port(volts:10,amps:3), off = Port(volts:0,amps:0)
  let start = Date()
  session.add(Sample(time:start,one:on,two:off))
  session.add(Sample(time:start.addingTimeInterval(1),one:off,two:on))
  session.add(Sample(time:start.addingTimeInterval(1),one:on,two:on))
  let header = SessionHeader(session,bytes:0)
  precondition(header.displayTitle([:]) == "30 W charging session")
  session.add(Sample(time:start.addingTimeInterval(2),one:on,two:on))
  precondition(header.displayTitle([:],current:session) == "60 W charging session")
  let restored = try JSONDecoder().decode(Session.self,from:JSONEncoder().encode(session))
  precondition(SessionHeader(restored,bytes:0).title([:]) == "60 W charging session")
  print("PASS • synchronized peak titles, rounding, live updates and reload")
}

do {
  var recording = Session()
  let start = Date(timeIntervalSince1970: 1000)
  let port = Port(volts: 9, amps: 1)
  for t in [0,2,7,8,14] {
    recording.add(Sample(time:start.addingTimeInterval(Double(t)),one:port,two:port,
                         elapsed:Double(t),interrupted:t == 8))
  }
  let plot = GraphWindow(recording,.voltage,seconds:60)
  func gap(_ t:Double) -> GraphGap? { plot.gap(at:start.addingTimeInterval(t)) }
  precondition(gap(1) == nil && gap(2) == nil && gap(7) == nil)
  precondition(gap(4)?.estimatedWh == 0.025 && gap(4)?.duration == 5)
  precondition(gap(7.5)?.duration == 1 && gap(7.5)?.estimatedWh == nil)
  precondition(gap(10)?.duration == 6 && gap(10)?.estimatedWh == nil)
  precondition(recording.duration-recording.covered-recording.skipped == 5)
  precondition(recording.skipped == 7 && recording.estimatedWh == 0.025)
  print("PASS • gap inspection uses the same intervals and energy as the recorder")
}

do {
  let p = IdlePolicy(enabled:false,discard:false,threshold:0.07,timeout:80,before:8,after:7,confirmation:1)
  let short = ActivityPreset.short.applying(to:p)
  precondition(short == IdlePolicy(enabled:false,discard:false,threshold:0.07,timeout:15,before:8,after:7,confirmation:2))
  precondition(ActivityPreset.standard.applying(to:p) == IdlePolicy(enabled:false))
  for preset in ActivityPreset.allCases {
    let result = preset.applying(to:p)
    precondition(!result.enabled && ActivityPreset.matching(result) == preset)
  }
  precondition(ActivityPreset.matching(p) == nil)
  precondition(SettingsQuery("  náS  history ").matches("Recording sync"))
  precondition(!SettingsQuery("USB key").matches("Connection"))
  precondition(SettingsQuery("USB key").matches("Device"))
  precondition(!SettingsQuery("  ").active)
  let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
  try FileManager.default.createDirectory(at:folder,withIntermediateDirectories:true)
  defer { try? FileManager.default.removeItem(at:folder) }
  try Data([1,2,3]).write(to:folder.appendingPathComponent("a.ctz"))
  try Data([4]).write(to:folder.appendingPathComponent("b.json"))
  let usage = try DiskUsage.read(folder,extension:"ctz")
  precondition(usage == DiskUsage(count:1,bytes:3))
  print("PASS • activity presets, custom settings, search aliases and storage totals")
}
