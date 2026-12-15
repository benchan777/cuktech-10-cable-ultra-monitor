import Foundation

let r = Radio()
let p = CBPeripheral()
let m = CBCentralManager(delegate: r, queue: .main)
r.scan()
r.centralManagerDidUpdateState(m)
precondition(r.scanning)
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
r.centralManager(m, didConnect: p)
let c = CBCharacteristic()
let s = CBService()
s.characteristics = [c]
p.services = [s]
r.peripheral(p, didDiscoverServices: nil)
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
r.togglePolling()
precondition(sink.isEmpty && !r.busy && !r.authorized && !r.sampling)
let testToken = "000102030405060708090a0b"
r.startLogin(testToken, remember: false)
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
let keys = try SessionKeys(token: hexToken(testToken)!, local: nonce, remote: remote)
push("0019", 13, remote)
push("0019", 12, keys.deviceProof)
ack("0019")
deliver("0010", [33, 0, 0, 0])
precondition(r.authorized && !r.report.contains(testToken))
func reply(_ n: Int, _ op: UInt8, _ payload: Bytes) throws {
  ack("001A")
  var frame = word(8192 + 5 + payload.count)
  frame += word(n + 1)
  frame.append(op)
  frame += payload
  let sealed = try PacketCipher(keys.device, keys.deviceIV, n).seal(frame)
  push("001B", 0, word(n) + sealed)
}
try reply(0, 240, [])
try reply(1, 3, [1, 2, 2, 0, 0, 0, 1, 16, 60])
precondition(r.brightness == 60)
r.setBrightness(80)
try reply(2, 1, [1, 2, 2, 0, 0, 0])
try reply(3, 3, [1, 2, 2, 0, 0, 0, 1, 16, 80])
precondition(r.brightness == 80 && !r.busy)
print("Authenticated mock transport and brightness read-back passed")
r.centralManager(m, didDisconnectPeripheral: p, error: nil)
precondition(!r.connected && r.status.contains("Reconnecting"))
r.stop()
precondition(r.selected == nil && r.firmware == "—")
print("Mock lifecycle passed")
sink = []
enabledNotifications = []
r.scan()
discover(207)
r.listen(r.devices[0])
r.mark("Idle")
discover(207)
precondition(r.capture.ads == 1 && r.capture.csv.contains("XX XX XX XX XX XX"))
let other = CBPeripheral()
r.centralManager(m, didDiscover: other, advertisementData: [:], rssi: -42)
precondition(r.capture.ads == 1)
r.connect(r.devices[0])
r.centralManager(m, didConnect: p)
for id in ["0005", "001C", "0017"] {
  let x = CBCharacteristic()
  x.uuid = CBUUID(string: id)
  x.properties = [.notify]
  s.characteristics?.append(x)
}
let vendor = CBService()
vendor.uuid = CBUUID(string: "EFCDAB89-6745-2301-EFCD-AB8967452301")
let aux = CBCharacteristic()
aux.uuid = CBUUID(string: "5F01")
aux.properties = [.indicate]
let custom = CBCharacteristic()
custom.uuid = vendor.uuid
custom.properties = [.read, .write]
vendor.characteristics = [aux, custom]
r.peripheral(p, didDiscoverCharacteristicsFor: s, error: nil)
r.peripheral(p, didDiscoverCharacteristicsFor: vendor, error: nil)
precondition(Set(enabledNotifications) == Set(["0005", "001A", "001B", "001C", "5F01"]))
r.peripheral(p, didUpdateNotificationStateFor: aux, error: nil)
precondition(r.subscribed["5F01"] == "On")
r.startLogin(testToken, remember: true)
r.setBrightness(25)
r.refresh()
deliver("001B", [1, 2, 3])
custom.value = Data([0, 1, 2, 3])
r.peripheral(p, didUpdateValueFor: custom, error: nil)
r.mark("OUT1")
custom.value = Data([0, 1, 2, 4])
r.peripheral(p, didUpdateValueFor: custom, error: nil)
precondition(r.capture.changes["Read Vendor"] == 1)
deliver("001B", [1, 2, 4])
aux.value = Data([64])
r.peripheral(p, didUpdateValueFor: aux, error: nil)
precondition(r.capture.notifications == 3 && r.capture.csv.contains("vs idle bytes 2"))
precondition(sink.isEmpty && !r.authorized && !r.busy)
r.stop()
precondition(r.capture.csv.contains("Stopped") && r.listening == nil)
print(
  "PASS • passive mode, device isolation, subscription allowlist, changed bytes, no command writes")
