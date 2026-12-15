import Foundation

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
