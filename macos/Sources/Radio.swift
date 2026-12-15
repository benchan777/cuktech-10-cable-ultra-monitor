import Combine
import CoreBluetooth
import Foundation
import UserNotifications

struct Nearby: Identifiable {
  let peripheral: CBPeripheral
  let beacon: Beacon?
  let signal: Int
  var id: UUID { peripheral.identifier }
}
final class Radio: NSObject, ObservableObject, CBCentralManagerDelegate, CBPeripheralDelegate {
  @Published var status = "Ready to scan"
  @Published var devices = [Nearby]()
  @Published var selected: Nearby?
  @Published var connected = false
  @Published var scanning = false
  @Published var firmware = "—"
  @Published var signal: Int?
  @Published var services = [String: [String]]()
  @Published var log = [String]()
  @Published var retry = true
  @Published var alerts = false
  private var central: CBCentralManager?
  private var interval: Timer?
  private var timeout: Timer?
  private var retryWork: DispatchWorkItem?
  private var attempts = 0
  private var wantsScan = false
  private var wanted: UUID?
  private let mi = CBUUID(string: "FE95")
  private var fw: CBCharacteristic?
  var report: String {
    var lines = ["Current • C2C615U", status, "Firmware " + firmware]
    if let b = selected?.beacon {
      lines.append("Product \(b.product) • v\(b.version) • \(b.auth) • registered \(b.registered)")
    }
    for key in services.keys.sorted() { lines += [key] + (services[key] ?? []) }
    return (lines + log).joined(separator: "\n")
  }
  func record(_ text: String) {
    log.append(Date.now.formatted(date: .omitted, time: .standard) + "  " + text)
    if log.count > 200 { log.removeFirst() }
  }
  func state(_ text: String) {
    status = text
    record(text)
  }
  func scan() {
    guard selected == nil else { return }
    wantsScan = true
    if central == nil {
      central = CBCentralManager(delegate: self, queue: .main)
    } else if let central {
      centralManagerDidUpdateState(central)
    }
  }
  func centralManagerDidUpdateState(_ manager: CBCentralManager) {
    if manager.state == .poweredOn {
      if wantsScan || wanted != nil {
        devices = []
        scanning = true
        manager.scanForPeripherals(
          withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
        state(wanted == nil ? "Scanning for C2C615U" : "Waiting for your cable")
      } else {
        state("Ready to scan")
      }
      return
    }
    scanning = false
    if wanted != nil && !retry { wanted = nil }
    clearLink()
    selected = nil
    switch manager.state {
    case .poweredOff: state("Turn on Bluetooth")
    case .unauthorized: state("Allow Bluetooth in System Settings → Privacy & Security")
    case .unsupported: state("Bluetooth unavailable on this Mac")
    default: state("Starting Bluetooth")
    }
  }
  func centralManager(
    _ manager: CBCentralManager, didDiscover p: CBPeripheral, advertisementData ad: [String: Any],
    rssi: NSNumber
  ) {
    guard scanning else { return }
    let data = (ad[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data])?[mi]
    let beacon = data.flatMap { Beacon($0) }
    let name = ad[CBAdvertisementDataLocalNameKey] as? String ?? p.name
    guard beacon?.matches ?? (name == "C2C615U") else { return }
    let idx = devices.firstIndex { $0.id == p.identifier }
    let item = Nearby(
      peripheral: p, beacon: beacon ?? idx.flatMap { devices[$0].beacon }, signal: rssi.intValue)
    if let idx {
      devices[idx] = item
    } else {
      devices.append(item)
      record("Found C2C615U • \(item.beacon?.auth ?? "name match")")
    }
    if wanted == item.id { connect(item) }
  }
  func connect(_ item: Nearby) {
    guard central?.state == .poweredOn, !connected else { return }
    central?.stopScan()
    wantsScan = false
    scanning = false
    wanted = item.id
    selected = item
    signal = item.signal
    state("Connecting")
    central?.connect(item.peripheral, options: nil)
    timeout?.invalidate()
    timeout = Timer.scheduledTimer(withTimeInterval: 16, repeats: false) { [weak self] _ in
      guard let self, !self.connected, self.wanted == item.id else { return }
      self.record("Connection timed out")
      self.central?.cancelPeripheralConnection(item.peripheral)
    }
  }
  private func clearLink() {
    timeout?.invalidate()
    interval?.invalidate()
    retryWork?.cancel()
    connected = false
    firmware = "—"
    fw = nil
    signal = nil
    services = [:]
  }
  func stop() {
    wanted = nil
    wantsScan = false
    attempts = 0
    scanning = false
    central?.stopScan()
    if let p = selected?.peripheral { central?.cancelPeripheralConnection(p) }
    selected = nil
    devices = []
    clearLink()
    state("Disconnected")
  }
  func centralManager(_ manager: CBCentralManager, didConnect p: CBPeripheral) {
    guard wanted == p.identifier else {
      manager.cancelPeripheralConnection(p)
      return
    }
    timeout?.invalidate()
    connected = true
    attempts = 0
    state("Connected · read only")
    p.delegate = self
    p.discoverServices(nil)
    p.readRSSI()
    interval = Timer.scheduledTimer(withTimeInterval: 5, repeats: true) { [weak p] _ in
      p?.readRSSI()
    }
  }
  func centralManager(_ manager: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?)
  { lost(p, error) }
  func centralManager(
    _ manager: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?
  ) { lost(p, error) }
  private func lost(_ p: CBPeripheral, _ error: Error?) {
    guard wanted == p.identifier, let item = selected else { return }
    if connected && alerts {
      let note = UNMutableNotificationContent()
      note.title = "Cable disconnected"
      note.body = "The Bluetooth link to C2C615U was lost."
      UNUserNotificationCenter.current().add(
        UNNotificationRequest(identifier: "cableLost", content: note, trigger: nil),
        withCompletionHandler: nil)
    }
    clearLink()
    if let error { record("Bluetooth error \((error as NSError).code)") }
    guard retry else {
      stop()
      return
    }
    attempts = min(attempts + 1, 5)
    let delay = min(30, 1 << attempts)
    state("Reconnecting in \(delay)s")
    let task = DispatchWorkItem { [weak self] in
      guard let self, self.wanted == item.id else { return }
      if self.retry { self.connect(item) } else { self.stop() }
    }
    retryWork = task
    DispatchQueue.main.asyncAfter(deadline: .now() + .seconds(delay), execute: task)
  }
  func peripheral(_ p: CBPeripheral, didReadRSSI rssi: NSNumber, error: Error?) {
    if wanted == p.identifier && connected && error == nil && rssi.intValue != 127 {
      signal = rssi.intValue
    }
  }
  func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
    guard wanted == p.identifier, connected else { return }
    guard error == nil else {
      record("Service discovery failed. Reconnect to retry.")
      return
    }
    for service in p.services ?? [] {
      services[service.uuid.uuidString] = []
      p.discoverCharacteristics(nil, for: service)
    }
    if services["FE95"] == nil { record("Expected Xiaomi service missing") }
  }
  func peripheral(
    _ p: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?
  ) {
    guard wanted == p.identifier, connected else { return }
    let key = service.uuid.uuidString
    guard error == nil else {
      record("Discovery failed for " + key)
      return
    }
    let flags: [(CBCharacteristicProperties, String)] = [
      (.read, "read"), (.notify, "notify"), (.indicate, "indicate"), (.write, "write"),
      (.writeWithoutResponse, "write NR"),
    ]
    var rows = [String]()
    for c in service.characteristics ?? [] {
      let codes = flags.filter { c.properties.contains($0.0) }.map { $0.1 }
      rows.append(c.uuid.uuidString + "   " + codes.joined(separator: " · "))
      if service.uuid == mi && c.uuid == CBUUID(string: "0004") && c.properties.contains(.read) {
        fw = c
        readFirmware()
      }
    }
    services[key] = rows
    record("\(key) • \(rows.count) characteristics")
  }
  func readFirmware() {
    guard let fw, connected else {
      record("Firmware characteristic unavailable")
      return
    }
    selected?.peripheral.readValue(for: fw)
  }
  func peripheral(_ p: CBPeripheral, didUpdateValueFor c: CBCharacteristic, error: Error?) {
    guard wanted == p.identifier, connected, c === fw else { return }
    guard error == nil, let bytes = c.value, let result = firmwareText(bytes) else {
      record("Firmware unavailable or malformed")
      return
    }
    firmware = result
    record("Firmware " + result)
  }
}
