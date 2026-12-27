import Foundation

let r = Radio()
let suite = "recovery." + UUID().uuidString
let defaults = UserDefaults(suiteName:suite)!
defer { defaults.removePersistentDomain(forName:suite) }
defaults.set(false,forKey:"idleEnabled") // Exercise continuous mode with rapid synthetic packets.
r.recoveryStore = defaults
precondition(r.connection == .offline && r.signalBars == 0)
let p = CBPeripheral()
let m = CBCentralManager(delegate: r, queue: .main)
r.scan()
r.centralManagerDidUpdateState(m)
precondition(r.scanning)
precondition(r.connection == .scanning)
func discover(_ prod: UInt8) {
  r.centralManager(
    m, didDiscover: p,
    advertisementData: [
      "data": [CBUUID(string: "FE95"): Data([0x10, 0x59, prod, 0x76, 0, 1, 2, 3, 4, 5, 6])]
    ], rssi: -58)
}
discover(1)
precondition(r.devices.isEmpty)
discover(207)
precondition(r.devices.count == 1)
r.connect(r.devices[0])
precondition(r.connection == .connecting)
r.centralManager(m, didConnect: p)
let c = CBCharacteristic()
let s = CBService()
s.characteristics = [c]
p.services = [s]
r.peripheral(p, didDiscoverServices: nil)
precondition(p.requestedServices == ["FE95"])
precondition(p.requestedCharacteristics.sorted() == ["0004","0010","0019","001A","001B"])
r.peripheral(p, didDiscoverCharacteristicsFor: s, error: nil)
precondition(p.read)
c.value = Data("2.1.1_0016".utf8)
r.peripheral(p, didUpdateValueFor: c, error: nil)
precondition(r.firmware == "2.1.1_0016")
for id in ["0010", "0019", "001A", "001B"] {
  let item = CBCharacteristic()
  item.uuid = CBUUID(string: id)
  item.properties = [.notify, .writeWithoutResponse]
  s.characteristics?.append(item)
}
r.peripheral(p, didDiscoverCharacteristicsFor: s, error: nil)
// Connected, with the MIoT channels discovered, before login.
r.refresh()
precondition(sink.isEmpty && !r.busy && !r.authorized)
let testToken = "000102030405060708090a0b"
precondition(r.connection == .needsKey && r.signalBars == 3)
r.fail("Simulated authentication failure")
precondition(r.connection == .failed)
r.startLogin(testToken, remember: false)
precondition(r.connection == .login && !r.loginFailed)
func deliver(_ id: String, _ b: Bytes) {
  let item = s.characteristics!.first { $0.uuid.uuidString == id }!
  item.value = Data(b)
  r.peripheral(p, didUpdateValueFor: item, error: nil)
}
func ack(_ id: String) {
  deliver(id, [0, 0, 1, 1])
  deliver(id, [0, 0, 1, 0])
}
func push(_ id: String, _ kind: UInt8, _ values: Bytes) {
  var channel = Channel()
  let header = try! channel.begin(kind, values)
  deliver(id, header)
  for f in channel.outgoing { deliver(id, f) }
}
precondition(sink.count == 2 && sink[0].1 == [36, 0, 0, 0])
ack("0019")
let nonce = Bytes(sink.last!.1.dropFirst(2))
let remote = Bytes(18..<34)
var keys = try SessionKeys(token: hexToken(testToken)!, local: nonce, remote: remote)
push("0019", 13, remote)
push("0019", 12, keys.deviceProof)
ack("0019")
deliver("0010", [33, 0, 0, 0])
precondition(r.authorized && !r.report.contains(testToken))
func reply(_ n: Int, _ op: UInt8, _ payload: Bytes, tid: Int? = nil) throws {
  ack("001A")
  var frame = word(8192 + 5 + payload.count)
  frame += word(tid ?? (n < 4 ? n + 1 : 5))
  frame.append(op)
  frame += payload
  let sealed = try PacketCipher(keys.device, keys.deviceIV, n).seal(frame)
  push("001B", 0, word(n) + sealed)
}
try reply(0, 3, [1, 2, 2, 0, 0, 0, 1, 16, 55])
precondition(r.brightness == 55)
r.refresh()
try reply(1, 3, [1, 2, 2, 0, 0, 0, 1, 16, 60])
precondition(r.brightness == 60)
r.setBrightness(80)
try reply(2, 1, [1, 2, 2, 0, 0, 0])
try reply(3, 3, [1, 2, 2, 0, 0, 0, 1, 16, 80])
precondition(r.brightness == 80 && !r.busy)
print("Authenticated mock transport and brightness read-back passed")
func sendPower(_ n: Int, _ id: UInt8, _ text: String, inline: Bool) throws {
  let frame: Bytes = [33,32,5,0,4,1,2,id,0,22,160] + Array(text.utf8)
  let sealed = try PacketCipher(keys.device, keys.deviceIV, n).seal(frame)
  let msg = word(n) + sealed
  if inline { deliver("001B", [0,0,2,0] + msg) }
  else { push("001B", 0, msg) }
}
r.refresh()
precondition(r.connection == .waiting)
let inputText = "000300ffff4e200fa0001e"
let outputText = "004e200bb8232807d00053"
try sendPower(4, 5, inputText, inline: true)
precondition(r.input?.watts == 80 && r.output == nil && r.busy)
try sendPower(5, 12, outputText, inline: false)
precondition(r.output?.one.watts == 60 && r.output?.two.watts == 18 && r.busy)
precondition(r.live.samples.last?.input?.watts == 80)
precondition(!r.report.contains(outputText) && r.live.exportCSV(live:true).contains("cable,"))
try reply(6, 3, [1, 2, 2, 0, 0, 0, 1, 16, 75])
precondition(r.brightness == 75 && !r.busy && r.output?.total == 78)
try sendPower(7, 12, "1" + outputText.dropFirst(), inline: true)
precondition(r.live.samples.count == 1)
r.expireReadings(at: Date().addingTimeInterval(16))
precondition(r.input == nil && r.output == nil && r.live.samples.count == 1)
precondition(r.connection == .stale)
try sendPower(8, 12, outputText, inline: true)
precondition(r.connection == .live)
precondition(r.output?.total == 78 && r.live.samples.count == 2)
print("PASS • encrypted inline and fragmented notifications interleaved with refresh, stale readings, live CSV")
r.setBrightness(65)
ack("001A")
deliver("001B", [0,0,2,0] + Bytes(repeating: 0, count: 14))
precondition(r.authorized && r.busy && r.output?.total == 78)
r.requestTimeout()
precondition(r.authorized && r.busy)
try reply(9, 3, [1,2,2,0,0,0,1,16,65],tid:7)
precondition(r.brightness == 65 && r.authorized && !r.busy)
try sendPower(10, 5, inputText, inline: true)
try sendPower(11, 12, outputText, inline: true)
precondition(r.powerRatio?.loss == 2 && r.powerRatio?.efficiency == 97.5)
precondition(r.report.contains("Discarded") && !r.report.contains(testToken) && !r.report.contains(inputText))
r.loadSettings()
for (i,key) in Property.settings.enumerated() {
  if i >= 8 {
    precondition(!r.busy && r.results[key] == "Manual only")
    r.retrySetting(key)
  }
  let n: UInt8 = key == .brightness ? 65 : key == .interval ? 5 : 0
  try reply(12+i,3,[1,UInt8(key.service),UInt8(key.id),0,0,0,1,16,n],tid:8+i)
}
precondition(r.settings.count == 10 && !r.busy)
r.apply(Property(2,11),1)
precondition(!r.busy)
r.apply(.safe2,1)
precondition(r.busy)
try reply(22,1,[1,4,6,0,0,0],tid:18)
try reply(23,3,[1,4,6,0,0,0,1,16,1],tid:19)
precondition(!r.busy && r.settings[.safe2] == 1 && r.settings[.safe1] == 0 && r.authorized)
precondition(r.results[.safe2] == "Confirmed")
r.retrySetting(.lock)
ack("001A")
r.requestTimeout()
precondition(r.busy && r.results[.lock] == "Retrying")
try reply(24,3,[1,2,13,0,0,0,1,0,1],tid:21)
precondition(!r.busy && r.settings[.lock] == 1)
r.retrySetting(.page)
ack("001A")
r.requestTimeout()
ack("001A")
r.requestTimeout()
precondition(!r.busy && r.settings[.page] == nil && r.results[.page] == "Timeout")
r.retrySetting(.page)
try reply(25,3,[1,2,14,0,0,0,1,16,1],tid:24)
precondition(r.settings[.page] == 1)
for (i,k) in [Property.ufcs1, .ufcs2, .safe1].enumerated() {
  r.apply(k,1)
  let fields: Bytes = [1,UInt8(k.service),UInt8(k.id),0,0,0]
  try reply(26+2*i,1,fields,tid:25+2*i)
  try reply(27+2*i,3,fields+[1,16,1],tid:26+2*i)
  precondition(r.results[k] == "Confirmed" && r.settings[k] == 1)
}
try sendPower(31,12,outputText,inline:false)
try sendPower(29,12,outputText,inline:false)
let longEvent: Bytes = [39,32,0,0,4,1,2,9,0,28,160] + Bytes(repeating:48,count:28)
let longMessage = word(32) + (try PacketCipher(keys.device,keys.deviceIV,32).seal(longEvent))
push("001B",0,longMessage)
push("001B",0,longMessage)
precondition(r.report.contains("duplicate counter"))
func checksum(_ data: Bytes) -> String {
  (data + [data.reduce(UInt8(0),&+)]).map { String(format:"%02X",$0) }.joined()
}
let deviceText = checksum([0,0x18,0xd1,0x12,0x34,0,0,0x05,0xac,0x56,0x78,0,0])
let ids: Bytes = [39,32,0,0,4,1,2,9,0,28,160] + Array(deviceText.utf8)
push("001B",0,word(35) + (try PacketCipher(keys.device,keys.deviceIV,35).seal(ids)))
precondition(!r.report.contains("FE95") && !r.report.contains("Changed offsets"))
precondition(!r.report.contains("Verified USB reports") && r.report.contains("2.1.1_0016"))
precondition(r.usb[0] == "Google 18D1:1234" && r.usb[1] == "Apple 05AC:5678")
let levelText = checksum([0,3,0,67,255,78,32,15,160,0])
try sendPower(34,5,levelText,inline:true)
precondition(r.battery[0] == 67 && r.battery[1] == nil)
try sendPower(33,5,inputText,inline:true)
precondition(r.battery[0] == 67 && r.packetStats["Verified out of order"] == 2 && r.packetStats["Superseded property"] == 1)
precondition(!r.report.contains("18D1") && !r.report.contains(deviceText))
r.expireReadings(at:Date().addingTimeInterval(16))
precondition(r.usb[0] == nil && r.battery[0] == nil)
print("PASS • reordered notifications, stale suppression, USB and battery decoding, expiry, log privacy")
precondition(r.packetStats.keys.contains { $0.hasPrefix("Verified 5 B end") })
precondition(r.packetStats.keys.contains { $0.hasPrefix("Verified 11 B end") })
precondition(!r.report.contains("Verified 5 B end") && !r.report.contains("Verified 11 B end"))
precondition(r.authorized && !r.busy && !r.report.contains(testToken))
print("PASS • individual lock retry, timeout limit, safe charging and UFCS read-back, 5/11-byte tails and stale counters")
var savedLive: Session?
r.peripheral(p,didReadRSSI:NSNumber(value:-53),error:nil)
r.peripheral(p,didReadRSSI:NSNumber(value:127),error:nil)
precondition(r.live.signals.count == 1 && r.live.signals.first?.dbm == -53)
let beforeReset = r.live.id
let firstArchive = r.activeArchive
let beforeSettings = r.settings
r.saveHistory = { _ in false }
precondition(!r.resetSession(expected:beforeReset))
precondition(r.live.id == beforeReset && r.live.samples.count == 3 && r.authorized)
r.saveHistory = { savedLive = $0; return true }
precondition(!r.resetSession(expected:UUID()))
precondition(r.resetSession(expected:beforeReset))
precondition(savedLive?.samples.count == 3 && savedLive?.signals.first?.dbm == -53)
precondition(r.live.id != beforeReset && r.activeArchive != firstArchive)
precondition(r.authorized && r.connected && r.live.samples.isEmpty && r.live.signals.isEmpty)
precondition(r.live.wattHours == 0 && r.live.paired == 0 && r.live.oneWh == 0 && r.live.twoWh == 0 && r.powerRatio == nil)
precondition(r.settings == beforeSettings)
try sendPower(36,5,levelText,inline:true)
try sendPower(37,12,outputText,inline:true)
precondition(r.connection == .live && r.authorized && r.live.samples.count == 1 && r.live.wattHours == 0)
try sendPower(38,12,outputText,inline:true)
let beforeLoss = r.live.wattHours
let sessionID = r.live.id
precondition(beforeLoss > 0 && r.live.samples.last?.battery1 == 67)
precondition(r.live.samples.last?.one.factor == nil && r.live.samples.last?.two.factor == nil)
print("PASS • reset rejected on save failure, archive before reset, signals, retained settings and authenticated updates")
print("PASS • rejected packet, missing write ACK, power recovery, controls, port isolation and loss")
r.centralManager(m, didDisconnectPeripheral: p, error: nil)
precondition(savedLive?.isLive == true && savedLive?.samples.count == 2)
precondition(r.output == nil && r.input == nil && r.live.samples.count == 2)
precondition(!r.connected && r.status.contains("Reconnecting"))
precondition(r.connection == .retrying)
print("PASS • connection states, authentication retry, signal, stale data and recovery")
let relaunched = Radio()
relaunched.recoveryStore = defaults
relaunched.savedSessions = { [savedLive!] }
relaunched.beginRecording(for:p.identifier)
precondition(relaunched.live.wattHours == beforeLoss && relaunched.live.samples.count == 2)
sink = []
r.connect(r.devices[0])
precondition(r.connection == .connecting)
r.centralManager(m, didConnect: p)
r.peripheral(p, didDiscoverCharacteristicsFor: s, error: nil)
r.firmware = "2.1.1_0016"
r.startLogin(testToken, remember:false)
ack("0019")
keys = try SessionKeys(token:hexToken(testToken)!,local:Bytes(sink.last!.1.dropFirst(2)),remote:remote)
push("0019",13,remote)
push("0019",12,keys.deviceProof)
ack("0019")
deliver("0010",[33,0,0,0])
precondition(r.cached[.safe2] == 1 && r.settings[.safe2] == nil)
try reply(0,3,[1,2,2,0,0,0,1,16,65],tid:31)
for (i,k) in [Property.safe1,.safe2,.ufcs1,.ufcs2].enumerated() {
  r.retrySetting(k)
  let v: UInt8 = i == 3 ? 0 : 1
  try reply(i+1,3,[1,UInt8(k.service),UInt8(k.id),0,0,0,1,16,v],tid:32+i)
  precondition(r.results[k] == (v == 1 ? "Retained" : "Changed"))
}
try sendPower(8,12,outputText,inline:true)
precondition(r.live.id == sessionID && r.live.samples.count == 3 && r.live.wattHours == beforeLoss)
precondition(r.live.samples.last?.interrupted == true && r.live.skipped > 0)
try sendPower(9,12,outputText,inline:true)
precondition(r.live.wattHours > beforeLoss)
print("PASS • authenticated reconnect, retained totals, checkpoint restore and excluded gap")
r.backgroundRefresh()
precondition(r.busy && r.results[.display] == "Reading")
r.stop()
precondition(r.selected == nil && r.live.samples.isEmpty && defaults.object(forKey:"unfinishedRecording.v1") == nil)
print("PASS • firmware-scoped cache and background refresh")
print("PASS • independent safe charging and UFCS retention checks after reconnect")
let accessory = Accessory(raw:"Google 18D1:4EE1")
let original = r.names[accessory.code]
r.rename(accessory,to:"  My test Pixel  ")
precondition(Radio().names[accessory.code] == "My test Pixel")
precondition(!r.report.contains("My test Pixel") && !r.report.contains(accessory.code))
r.rename(accessory,to:original ?? "")
precondition(r.names[accessory.code] == original)
print("PASS • device name persistence, reset and report privacy")

do {
  let radio = Radio()
  radio.recoveryStore = defaults
  defaults.set(true,forKey:"idleEnabled")
  var files = [UUID:Session]()
  radio.saveHistory = { value in files[value.id] = value; return true }
  let cable = UUID()
  radio.beginRecording(for:cable)
  let base = Date()
  for t in 0...500 {
    let on = (100...105).contains(t) || (160...180).contains(t) || (470...500).contains(t)
    radio.capture(Sample(time:base.addingTimeInterval(Double(t)),one:Port(volts:10,amps:on ? 1 : 0),two:Port(volts:0,amps:0),elapsed:Double(t)))
    if t == 102 { precondition(files.isEmpty && !radio.recordingActive && radio.currentRecording == nil) }
    if t == 105 { precondition(radio.currentRecording?.samples.count == 11) }
    if t == 150 { precondition(radio.currentRecording?.samples.last?.elapsed == 110) }
    if t == 181 { precondition(radio.currentRecording?.samples.last?.elapsed == 181) }
    if t == 301 { precondition(radio.currentRecording == nil) }
    if t == 301 {
      precondition(!radio.recordingActive && files.count == 1 && radio.segments.isEmpty)
      let first = files.values.first!
      precondition(first.duration == 90 && first.samples.first?.elapsed == 95 && first.samples.last?.elapsed == 185)
      precondition(first.exportCSV(live:true).split(separator:"\n")[1].contains(",0.0,start,"))
    }
  }
  radio.finishRecording()
  precondition(files.count == 2 && files.values.contains { $0.duration == 35 })
  print("PASS • standby, checkpoint boundaries, relative CSV time and independent automatic recordings")
}

do {
  let device = Accessory(raw:"USB 04B4:F6E8")
  let previous = r.names[device.code]
  defer { r.rename(device,to:previous ?? "") }
  func row(_ first: String?, _ second: String?) -> SessionHeader {
    var s = Session()
    s.isLive = true
    var sample = Sample.example(Date(),0)
    sample.device1 = first
    sample.device2 = second
    s.add(sample)
    return SessionHeader(s,bytes:1)
  }
  let old = row(device.raw,nil)
  precondition(old.products().map(\.code) == [device.code])
  r.rename(old.products()[0],to:"Desk charger")
  let names = Radio().names
  precondition(old.displayTitle(names) == "Desk charger")
  precondition(row(nil,"04b4:f6e8").displayTitle(names) == "Desk charger")
  precondition(row(device.raw,"18D1:4EE1").products().count == 2)
  precondition(row(device.raw,device.code).products().count == 1)
  precondition(row("0000:FFFF","bad").products().isEmpty)
  r.rename(device,to:"")
  precondition(old.displayTitle(r.names) == device.raw)
  print("PASS • saved USB product aliases across relaunch, output changes and reset")
}
