import Foundation

@propertyWrapper struct Published<T> { var wrappedValue: T }
protocol ObservableObject {}
protocol CBCentralManagerDelegate {}
protocol CBPeripheralDelegate {}
struct CBUUID: Hashable {
  var uuidString: String
  init(string: String) { uuidString = string }
}
let CBCentralManagerScanOptionAllowDuplicatesKey = "dupes"
let CBAdvertisementDataServiceDataKey = "data"
let CBAdvertisementDataLocalNameKey = "name"
class CBCharacteristic {
  var uuid = CBUUID(string: "0004")
  var properties: CBCharacteristicProperties = [.read]
  var value: Data?
}
struct CBCharacteristicProperties: OptionSet {
  let rawValue: Int
  static let read = Self(rawValue: 1), notify = Self(rawValue: 2), indicate = Self(rawValue: 4),
    write = Self(rawValue: 8), writeWithoutResponse = Self(rawValue: 16)
}
class CBService {
  var uuid = CBUUID(string: "FE95")
  var characteristics: [CBCharacteristic]?
}
class CBPeripheral {
  var identifier = UUID()
  var name: String? = "C2C615U"
  weak var delegate: Radio?
  var services: [CBService]?
  var read = false
  var requestedServices = [String]()
  var requestedCharacteristics = [String]()
  func discoverServices(_ services: [CBUUID]?) { requestedServices = services?.map { $0.uuidString } ?? [] }
  func discoverCharacteristics(_ characteristics: [CBUUID]?, for service: CBService) { requestedCharacteristics = characteristics?.map { $0.uuidString } ?? [] }
  func readRSSI() {}
  func readValue(for c: CBCharacteristic) { read = true }
}
class CBCentralManager {
  enum State { case poweredOn, poweredOff, unauthorized, unsupported }
  var state = State.poweredOn
  init(delegate: Radio, queue: DispatchQueue) {}
  func scanForPeripherals(withServices: [CBUUID]?, options: [String: Any]) {}
  func stopScan() {}
  func connect(_ p: CBPeripheral, options: [String: Any]?) {}
  func cancelPeripheralConnection(_ p: CBPeripheral) {}
}
class UNMutableNotificationContent { var title = "", body = "" }
struct UNNotificationRequest {
  let identifier: String, content: UNMutableNotificationContent, trigger: Int?
}
final class UNUserNotificationCenter {
  static func current() -> UNUserNotificationCenter { Self.init() }
  func add(_ req: UNNotificationRequest, withCompletionHandler: ((Error?) -> Void)?) {}
}
enum TestWrite { case withoutResponse }
extension CBCharacteristic { var isNotifying: Bool { properties.contains(.notify) || properties.contains(.indicate) } }
extension CBPeripheral {
  var canSendWriteWithoutResponse: Bool { true }
  func maximumWriteValueLength(for type: TestWrite) -> Int { 20 }
  func writeValue(_ data: Data, for c: CBCharacteristic, type: TestWrite) {
    sink.append((c.uuid.uuidString, Bytes(data)))
  }
  func setNotifyValue(_ on: Bool, for c: CBCharacteristic) {
    if on { enabledNotifications.append(c.uuid.uuidString) }
  }
}
var sink = [(String, Bytes)]()
let CBAdvertisementDataManufacturerDataKey = "manufacturer"
var enabledNotifications = [String]()
