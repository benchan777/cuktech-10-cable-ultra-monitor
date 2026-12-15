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
r.centralManager(m, didDisconnectPeripheral: p, error: nil)
precondition(!r.connected && r.status.contains("Reconnecting"))
r.stop()
precondition(r.selected == nil && r.firmware == "—")
print("Mock lifecycle passed")
