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
  @Published var retry = UserDefaults.standard.object(forKey:"reconnect") as? Bool ?? true { didSet { UserDefaults.standard.set(retry,forKey:"reconnect") } }
  @Published var alerts = UserDefaults.standard.bool(forKey:"disconnectAlerts") { didSet { UserDefaults.standard.set(alerts,forKey:"disconnectAlerts") } }
  @Published var access = "No authenticated session"
  @Published var busy = false
  @Published var authorized = false
  @Published private(set) var loginFailed = false
  @Published private(set) var waitingTooLong = false
  private var loginTime: Date?
  enum Connection: String {
    case live = "Connected", stale = "Readings stale", failed = "Authentication failed"
    case waiting = "Waiting for data", connecting = "Connecting", retrying = "Reconnecting"
    case login = "Authenticating", needsKey = "Authorize", offline = "Disconnected"
    case scanning = "Scanning", listening = "Listening"
  }
  var connection: Connection {
    if listening != nil { return .listening }
    if !connected {
      if status.hasPrefix("Reconnecting") { return .retrying }
      if selected != nil { return .connecting }
      return scanning ? .scanning : .offline
    }
    if loginFailed { return .failed }
    if !authorized { return busy ? .login : .needsKey }
    if output != nil { return .live }
    return waitingTooLong || !live.samples.isEmpty ? .stale : .waiting
  }
  var signalBars: Int {
    guard let strength = signal else { return 0 }
    return strength >= -55 ? 4 : strength >= -67 ? 3 : strength >= -80 ? 2 : 1
  }
  @Published var hasKey = false
  @Published var readings = [Int: String]()
  @Published var brightness: Int?
  @Published var live = Session()
  @Published private(set) var input: Port?
  @Published private(set) var output: Sample?
  private var inputTime: Date?
  private var origin = ContinuousClock.now
  private var inputTick: Double?
  private var elapsedSeconds: Double {
    let d = origin.duration(to: .now).components
    return Double(d.seconds) + Double(d.attoseconds) / 1e18
  }
  @Published private(set) var factors = [1.0,1.0]
  func calibrate(_ values: [Double]) {
    guard let id = selected?.id, values.count == 2, values.allSatisfy({ (0.8...1.2).contains($0) }) else { return }
    factors = values
    UserDefaults.standard.set(values,forKey:"calibration." + id.uuidString)
    rolling = RollingPower()
    powerRatio = nil
    record("Output calibration updated for subsequent samples")
  }
  @Published private(set) var telemetry = [String:String]()
  private var previousBytes = [String:[UInt8]]()
  private var changedBytes = [String:Set<Int>]()
  private func inspect(_ field: SpecFrame.Result) {
    let key = field.key.label
    guard field.bytes.count <= 256, telemetry.count < 64 || telemetry[key] != nil else { return }
    var data = field.bytes
    var offsets = Array(data.indices)
    if field.key.service == 2, [5,9,12].contains(field.key.id), let text = field.string,
       let packet = CablePower.checked(text,length:field.key.id == 9 ? 14 : 11) {
      data = packet
      offsets = field.key.id == 9 ? [0,5,6,11,12] : field.key.id == 5 ? [0,2,9] : [0,9]
    }
    if let prior = previousBytes[key] {
      for i in offsets where prior.indices.contains(i) && prior[i] != data[i] {
        changedBytes[key,default:[]].insert(i)
      }
    }
    previousBytes[key] = data
    let changes = (changedBytes[key] ?? []).sorted().map { String($0) }.joined(separator:", ")
    telemetry[key] = String(data.count) + " B  ·  Changed offsets " + (changes.isEmpty ? "—" : changes)
  }
  private var freshness: Timer?
  func expireReadings(at now: Date) {
    if let loginTime, live.samples.isEmpty, now.timeIntervalSince(loginTime) >= 15 { waitingTooLong = true }
    for i in 0..<2 { sockets[i].expire(now) }
    powerRatio = rolling.values(at: now)
    if let time = inputTime, now.timeIntervalSince(time) >= 15 {
      input = nil
      inputTime = nil
    }
    if let sample = output, now.timeIntervalSince(sample.time) >= 15 { output = nil; record("Output stale • 15s without data") }
  }
  private var pendingKey: Bytes?
  private var login: Login?
  private var secure: SecureLink?
  private var chars = [String: CBCharacteristic]()
  private var subscriptions = Set<String>()
  private var wire = [String: Channel]()
  private var queue = [(CBCharacteristic, Data)]()
  private var deadline: Timer?
  @Published var settings = [Property: Int]()
  @Published var autoLaunch = UserDefaults.standard.object(forKey: "autoLaunch") as? Bool ?? true {
    didSet { UserDefaults.standard.set(autoLaunch, forKey: "autoLaunch") }
  }
  private var launched = false
  private let targetKey = "verifiedCable"
  var saveHistory: ((Session) -> Bool)?
  private var archive = Session()
  var activeArchive: UUID? { authorized ? archive.id : nil }
  private var deferredSettings = false
  private var lastSave = Date.distantPast
  @discardableResult func checkpoint() -> Bool {
    guard !archive.samples.isEmpty || !archive.signals.isEmpty else { return true }
    guard saveHistory?(archive) == true else {
      record("Session save failed")
      return false
    }
    lastSave = Date()
    return true
  }
  @discardableResult func resetSession(expected id:UUID) -> Bool {
    guard connected, authorized, live.id == id, !live.samples.isEmpty || !live.signals.isEmpty else { return false }
    guard checkpoint() else { return false }
    archive = Session()
    live = Session()
    lastSave = .distantPast
    rolling = RollingPower()
    powerRatio = nil
    outputCount = 0
    input = nil
    inputTime = nil
    inputTick = nil
    output = nil
    origin = .now
    loginTime = Date()
    waitingTooLong = false
    access = "Authenticated · waiting for output"
    record("Session saved and reset · connection retained")
    selected?.peripheral.readRSSI()
    return true
  }
  func launch() {
    guard !launched else { return }
    launched = true
    guard autoLaunch, let value = UserDefaults.standard.string(forKey: targetKey),
      let id = UUID(uuidString: value), Vault.load(id) != nil else { return }
    wanted = id
    scan()
  }
  private var rolling = RollingPower()
  @Published private(set) var powerRatio: (efficiency: Double, loss: Double)?
  @Published private(set) var sockets = [Socket(),Socket()]
  @Published private(set) var names = UserDefaults.standard.dictionary(forKey: "usbNames") as? [String:String] ?? [:]
  func rename(_ accessory: Accessory, to name: String) {
    let value = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(36))
    names[accessory.code] = value.isEmpty ? nil : value
    UserDefaults.standard.set(names, forKey: "usbNames")
  }
  var usb: [String?] { sockets.map { $0.attached == false ? nil : $0.id } }
  var battery: [Int?] { sockets.map { $0.level } }
  @Published var results = [Property:String]()
  @Published var packetStats = [String:Int]()
  @Published var cached = [Property:Int]()
  private var newest = [Property:Int]()
  private var background: Timer?
  private var cacheID: String?
  private var retrying = false
  func shown(_ key: Property) -> Int? { settings[key] ?? cached[key] }
  private func prepareCache(_ id: UUID) {
    let savedFactors = UserDefaults.standard.array(forKey:"calibration." + id.uuidString) as? [Double]
    if let f = savedFactors, f.count == 2, f.allSatisfy({ (0.8...1.2).contains($0) }) { factors = f }
    cacheID = "cableSettings." + id.uuidString + "." + firmware
    for key in Property.settings {
      if let name = cacheID, let value = UserDefaults.standard.object(forKey: name + "." + key.label) as? Int,
        key.allowed(value) { cached[key] = value }
    }
  }
  private func store(_ key: Property, _ value: Int) {
    guard let name = cacheID else { return }
    if cached[key] != value {
      cached[key] = value
      UserDefaults.standard.set(value, forKey: name + "." + key.label)
    }
    if key == .lock || key == .page {
      UserDefaults.standard.set(true,forKey: name + ".supported." + key.label)
    }
  }
  private func automaticKeys() -> [Property] {
    Property.settings.filter { key in
      guard key == .lock || key == .page else { return true }
      let flag = cacheID.flatMap { UserDefaults.standard.object(forKey: $0 + ".supported." + key.label) as? Bool }
      let include = flag ?? (firmware != "2.1.1_0016")
      if !include { results[key] = "Manual only" }
      return include
    }
  }
  func backgroundRefresh() {
    guard authorized else { return }
    if busy { deferredSettings = true; return }
    reads = automaticKeys().filter { $0 != .brightness || brightness == nil }
    nextSetting()
  }
  private var checked = Set<Property>()
  private func preference(_ key: Property) -> String? {
    selected.map { "lastConfirmed." + $0.id.uuidString + "." + key.label }
  }
  private var reads = [Property]()
  private var target: Property?
  private var expected: Int?
  private var tid = 0
  @Published var settingNote = ""
  private var requestStart = Date()
  private var rejectedPackets = 0
  private var outputCount = 0
  private let stamp: DateFormatter = {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "en_US_POSIX")
    formatter.dateFormat = "HH:mm:ss.SSS"
    return formatter
  }()
  private var pendingOp: Int?
  private var reconnectID: UUID?
  @Published var listening: UUID?
  @Published var capture = Capture()
  @Published var subscribed = [String: String]()
  @Published var updates = 0
  private var observeChars = [String: CBCharacteristic]()
  private var pendingReads = Set<String>()
  private let vendor = "EFCDAB89-6745-2301-EFCD-AB8967452301"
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
    var lines = ["Cuktech 0.13 • C2C615U", status, "Firmware " + firmware]
    if let b = selected?.beacon {
      lines.append("Product \(b.product) • v\(b.version) • \(b.auth) • registered \(b.registered)")
    }
    for key in services.keys.sorted() { lines += [key] + (services[key] ?? []) }
    lines.append(access)
    lines.append(live.stats)
    lines.append(String(format:"Coverage %.1f%% • %d estimated intervals • %d excluded • %.2f s excluded",live.coverage ?? 0,live.shortGaps,live.gaps-live.shortGaps,live.skipped))
    for key in Property.settings {
      if let status = results[key] { lines.append("Setting " + key.label + " • " + status) }
    }
    for name in packetStats.keys.sorted() { lines.append(name + " • " + String(packetStats[name] ?? 0)) }
    return (lines + log).joined(separator: "\n")
  }
  func record(_ text: String) {
    log.append(stamp.string(from: Date()) + "  " + text)
    if log.count > 600 { log.removeFirst() }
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
    guard beacon?.matches ?? (name == "C2C615U" || listening == p.identifier) else { return }
    if let id = listening {
      guard p.identifier == id else { return }
      var fields = [String: Data]()
      for (key, value) in (ad[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data]) ?? [:] {
        fields[key.uuidString] = value
      }
      if let manufacturer = ad[CBAdvertisementDataManufacturerDataKey] as? Data {
        fields["Manufacturer"] = manufacturer
      }
      capture.advertisement(fields)
      updates &+= 1
    }
    let idx = devices.firstIndex { $0.id == p.identifier }
    let item = Nearby(
      peripheral: p, beacon: beacon ?? idx.flatMap { devices[$0].beacon }, signal: rssi.intValue)
    if let idx {
      devices[idx] = item
    } else {
      devices.append(item)
      record("Found C2C615U • \(item.beacon?.auth ?? "name match")")
    }
    if wanted == item.id && selected == nil && item.beacon?.matches == true { connect(item) }
  }
  func connect(_ item: Nearby) {
    guard central?.state == .poweredOn, !connected else { return }
    if let id = listening {
      guard item.id == id else { return }
      capture.event("Connecting for notifications")
    }
    central?.stopScan()
    wantsScan = false
    scanning = false
    if listening == nil { reconnectID = item.id }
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
    if listening != nil {
      capture.event("Link closed")
      updates &+= 1
    }
    observeChars = [:]
    pendingReads = []
    subscribed = [:]
    endAccess()
    chars = [:]
    hasKey = false
    live = Session()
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
    if listening != nil {
      capture.event("Stopped")
      listening = nil
      updates &+= 1
    }
    reconnectID = nil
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
    state(listening == nil ? "Connected · read only" : "Listening · connected")
    if listening != nil {
      capture.event("Connected")
      updates &+= 1
    }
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
    record("Bluetooth link lost")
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
      if authorized {
        let reading = SignalSample(time:Date(),dbm:rssi.intValue)
        live.signals.append(reading)
        archive.isLive = true
        archive.signals.append(reading)
        if live.signals.count > 3600 { live.signals.removeFirst() }
      }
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
      if service.uuid == mi { chars[c.uuid.uuidString] = c }
      if listening != nil {
        let uuid = c.uuid.uuidString
        if (key == "FE95" && ["0005", "001A", "001B", "001C"].contains(uuid))
          || (key == vendor && [vendor, "5F01"].contains(uuid))
        {
          let label = uuid == vendor ? "Vendor" : uuid
          observeChars[label] = c
          if c.properties.contains(.notify) || c.properties.contains(.indicate) {
            subscribed[label] = "Pending"
            p.setNotifyValue(true, for: c)
          } else if c.properties.contains(.read) {
            snapshot(label)
          }
        }
      }
      let codes = flags.filter { c.properties.contains($0.0) }.map { $0.1 }
      rows.append(c.uuid.uuidString + "   " + codes.joined(separator: " · "))
      if service.uuid == mi && c.uuid == CBUUID(string: "0004") && c.properties.contains(.read) {
        fw = c
        readFirmware()
      }
    }
    services[key] = rows
    if service.uuid == mi && listening == nil {
      hasKey = Vault.load(p.identifier) != nil
      record(hasKey ? "Keychain item available" : "No accessible saved key")
      if reconnectID == p.identifier, hasKey { startLogin("", remember: true) }
    }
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
    guard wanted == p.identifier, connected else { return }
    if listening == p.identifier, let id = observeChars.first(where: { $0.value === c })?.key {
      let read = pendingReads.remove(id) != nil
      if let error {
        capture.event("Data error " + id + " code " + String((error as NSError).code))
      } else if let data = c.value {
        capture.sample((read ? (c.isNotifying ? "Sample " : "Read ") : "Notify ") + id, data)
      } else {
        capture.event("No value " + id)
      }
      updates &+= 1
      return
    }
    if c !== fw {
      guard chars[c.uuid.uuidString] === c, login != nil || secure != nil else { return }
      guard error == nil, let data = c.value else {
        if authorized {
          record("Notification error • " + c.uuid.uuidString + " • code " + String((error as NSError?)?.code ?? -1))
          return
        }
        fail("Notification failed")
        return
      }
      receive(c.uuid.uuidString, Bytes(data))
      return
    }
    guard error == nil, let bytes = c.value, let result = firmwareText(bytes) else {
      record("Firmware unavailable or malformed")
      return
    }
    firmware = result
    record("Firmware " + result)
  }
  func endAccess() {
    deadline?.invalidate()
    checkpoint()
    archive = Session()
    lastSave = .distantPast
    results = [:]
    retrying = false
    background?.invalidate()
    cacheID = nil
    telemetry = [:]
    previousBytes = [:]
    changedBytes = [:]
    factors = [1,1]
    origin = .now
    inputTick = nil
    cached = [:]
    sockets = [Socket(),Socket()]
    rolling = RollingPower()
    powerRatio = nil
    newest = [:]
    checked = []
    settings = [:]
    target = nil
    expected = nil
    reads = []
    deferredSettings = false
    if authorized { record("Session closed • outputs \(outputCount) • discarded packets \(rejectedPackets)") }
    rejectedPackets = 0
    outputCount = 0
    settingNote = ""
    freshness?.invalidate()
    freshness = nil
    input = nil
    inputTime = nil
    output = nil
    pendingKey = nil
    login = nil
    secure = nil
    authorized = false
    loginFailed = false
    waitingTooLong = false
    loginTime = nil
    busy = false
    access = "No authenticated session"
    wire = [:]
    queue = []
    subscriptions = []
    pendingOp = nil
    readings = [:]
    brightness = nil
    live = Session()
  }
  func fail(_ message: String) {
    reconnectID = nil
    endAccess()
    loginFailed = true
    access = message
    record(message)
    if connected { status = "Connected · read only" }
  }
  private func watchdog(_ stage: String) {
    deadline?.invalidate()
    var seconds: Double = authorized ? 4 : 15
    if pendingOp == 2, let key = target { seconds = key == .lock || key == .page ? 1.1 : 1.8 }
    deadline = Timer.scheduledTimer(withTimeInterval: seconds, repeats: false) { [weak self] _ in
      guard let self else { return }
      if self.authorized, self.pendingOp != nil {
        self.requestTimeout()
        return
      }
      self.fail(stage + " timed out. Reconnect to retry.")
    }
  }
  func requestTimeout() {
    guard authorized, let op = pendingOp else { return }
    deadline?.invalidate()
    busy = false
    pendingOp = nil
    wire["001A"] = nil
    settingNote = op == 0 ? "No write confirmation. Check the cable before trying again." : "Read timed out."
    record("#\(tid) " + settingNote + " Listening for telemetry.")
    if let key = target {
      settings[key] = nil
      if key == .brightness { brightness = nil }
      if op == 0 { readSetting(key); return }
      if retryRead(key, reason: "Timeout") { return }
    }
    nextSetting()
  }
  private func retryRead(_ key: Property, reason: String) -> Bool {
    if !retrying {
      record("Retry read " + key.label + " • " + reason)
      readSetting(key, retry: true)
      return true
    }
    if let name = cacheID, key == .lock || key == .page {
      UserDefaults.standard.set(false, forKey: name + ".supported." + key.label)
    }
    results[key] = reason
    record("Unavailable " + key.label + " • " + reason)
    return false
  }
  func forget() {
    guard let id = selected?.id else { return }
    if Vault.forget(id) {
      for key in Property.settings {
        if let name = preference(key) { UserDefaults.standard.removeObject(forKey: name) }
      }
      hasKey = false
      reconnectID = nil
      if UserDefaults.standard.string(forKey: targetKey) == id.uuidString { UserDefaults.standard.removeObject(forKey: targetKey) }
      record("Removed saved device key")
    } else {
      record("Keychain removal failed")
    }
  }
  func startLogin(_ text: String, remember: Bool) {
    guard listening == nil, connected, !busy, !authorized, let item = selected,
      let beacon = item.beacon,
      beacon.matches, beacon.mode == 2, beacon.registered
    else { return }
    guard let secret = text.isEmpty ? Vault.load(item.id) : hexToken(text) else {
      access = "Enter the 24 hexadecimal characters of the device token."
      return
    }
    let endpoints = ["0010", "0019", "001A", "001B"]
    guard
      endpoints.allSatisfy({
        chars[$0]?.properties.contains([.notify, .writeWithoutResponse]) == true
      })
    else {
      access = "Waiting for Xiaomi characteristics"
      return
    }
    reconnectID = nil
    endAccess()
    busy = true
    login = Login(secret)
    record(text.isEmpty ? "Login using Keychain" : "Login using provided device token")
    pendingKey = remember && !text.isEmpty ? secret : nil
    if text.isEmpty { reconnectID = item.id }
    access = "Enabling notifications"
    record(access)
    watchdog(access)
    for id in endpoints { if let c = chars[id], !c.isNotifying { subscriptions.insert(id) } }
    let needed = subscriptions
    for id in needed { if let c = chars[id] { item.peripheral.setNotifyValue(true, for: c) } }
    if needed.isEmpty { beginLogin() }
  }
  func peripheral(
    _ p: CBPeripheral, didUpdateNotificationStateFor c: CBCharacteristic, error: Error?
  ) {
    if listening == p.identifier, connected,
      let name = observeChars.first(where: { $0.value === c })?.key
    {
      let state = error == nil && c.isNotifying ? "On" : "Unavailable"
      subscribed[name] = state
      capture.event(name + " notifications " + state)
      updates &+= 1
      if name == "0005" { snapshot(name) }
      return
    }
    let id = c.uuid.uuidString
    guard connected, wanted == p.identifier, chars[id] === c, subscriptions.remove(id) != nil else {
      return
    }
    guard error == nil, c.isNotifying else {
      fail("Unable to subscribe to " + id)
      return
    }
    record("Subscribed • " + id)
    if subscriptions.isEmpty { beginLogin() }
  }
  private func beginLogin() {
    guard var flow = login, let command = try? flow.begin() else {
      fail("Login unavailable")
      return
    }
    login = flow
    access = "Waiting for cable proof"
    record(access)
    watchdog(access)
    write("0010", [0x24, 0, 0, 0])
    write("0019", command)
  }
  private func write(_ id: String, _ data: Bytes) {
    guard listening == nil else { return }
    guard let c = chars[id], queue.count < 256 else {
      fail("Channel unavailable")
      return
    }
    queue.append((c, Data(data)))
    drain()
  }
  private func drain() {
    guard connected, let p = selected?.peripheral else { return }
    while !queue.isEmpty && p.canSendWriteWithoutResponse {
      let (c, data) = queue.removeFirst()
      guard data.count <= p.maximumWriteValueLength(for: .withoutResponse) else {
        fail("Packet too long")
        return
      }
      p.writeValue(data, for: c, type: .withoutResponse)
    }
  }
  func peripheralIsReady(toSendWriteWithoutResponse p: CBPeripheral) {
    if wanted == p.identifier { drain() }
  }
  private func receive(_ id: String, _ data: Bytes) {
    var detail = "fragment"
    if let channel = wire[id], channel.count > 0 {
      detail = "part \(channel.next)/\(channel.count)"
    }
    do {
      if var flow = login {
        if id == "0019" {
          let responses = try flow.process(data)
          login = flow
          if flow.phase == .approval { access = "Cable verified · awaiting approval" }
          for fragment in responses { write(id, fragment) }
        } else if id == "0010" {
          try flow.accept(data)
          guard let keys = flow.keys, let id = selected?.id else { throw SessionError.invalid }
          secure = SecureLink(keys)
          login = nil
          deadline?.invalidate()
          loginTime = Date()
          authorized = true
          busy = false
          access = "Authenticated"
          state("Authenticated · Standard")
          if let token = pendingKey {
            hasKey = Vault.save(token, id)
            if hasKey { reconnectID = id; record("Verified key saved") } else { record("Keychain unavailable. Session only.") }
          }
          if hasKey && reconnectID == id { UserDefaults.standard.set(id.uuidString, forKey: targetKey) }
          pendingKey = nil
          freshness = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            self?.expireReadings(at: Date())
          }
          prepareCache(id)
          background = Timer.scheduledTimer(withTimeInterval: 0.6, repeats: false) { [weak self] _ in
            self?.backgroundRefresh()
          }
          readBrightness()
        }
        return
      }
      guard secure != nil, id == "001A" || id == "001B" else {
        if authorized { record("Session notification • \(id) • bytes \(data.count)") }
        return
      }
      var channel = wire[id] ?? Channel()
      let output = try channel.receive(data)
      wire[id] = channel
      for part in output.writes { write(id, part) }
      guard let encrypted = output.message else { return }
      detail += " • assembled \(encrypted.count) B"
      guard let frame = try secure?.read(encrypted) else { return }
      let counter = u16(encrypted)
      if secure?.reordered == true { packetStats["Verified out of order", default:0] += 1 }
      if data.count == 5 || data.count == 11 {
        let name = "Verified \(data.count) B end • assembled \(encrypted.count) B • op \(frame.opcode)"
        packetStats[name,default:0] += 1
      }
      if frame.opcode == 4 {
        if frame.version == 2, let fields = frame.properties() { update(fields, counter: counter) }
        return
      }
      if frame.opcode == 7 { return }
      record("Reply #\(frame.transaction) • v\(frame.version) • opcode \(frame.opcode) • \(id)")
      guard frame.transaction == tid, let op = pendingOp else {
        record("Ignored unmatched reply")
        return
      }
      guard frame.version == 2, frame.opcode == op + 1 else {
        record("Unexpected reply for #\(tid). Waiting for opcode \(op + 1)")
        return
      }
      deadline?.invalidate()
      pendingOp = nil
      busy = false
      wire["001A"] = nil
      record("#\(tid) completed in \(Int(Date().timeIntervalSince(requestStart)*1000)) ms")
      if op == 0 {
        guard let key = target else { return }
        let ok = frame.body == [1, UInt8(key.service), UInt8(key.id), 0, 0, 0]
        record(ok ? "Write acknowledged" : "Unconfirmed write response")
        settingNote = "Checking setting…"
        readSetting(key)
        return
      }

      guard let props = frame.properties() else {
        if let key = target {
          settings[key] = nil
          if key == .brightness { brightness = nil }
        }
        settingNote = "Unsupported read response."
        record(settingNote)
        if let key = target, retryRead(key, reason: "Format") { return }
        nextSetting()
        return
      }
      update(props, counter: counter)
      if let key = target {
        if let latest = newest[key], latest > counter {
          results[key] = "Newer update"
          record("Superseded reply " + key.label)
          nextSetting()
          return
        }
        if newest[key] == counter, let value = props.first(where: { $0.key == key })?.settingValue {
          results[key] = "Available"
          if let name = preference(key) {
            if let expected {
              results[key] = expected == value ? "Confirmed" : "Mismatch"
              if expected == value { UserDefaults.standard.set(value, forKey: name) }
              checked.insert(key)
            } else if !checked.contains(key), let saved = UserDefaults.standard.object(forKey: name) as? Int {
              results[key] = saved == value ? "Retained" : "Changed"
              checked.insert(key)
            }
          }
          if let expected {
            settingNote = expected == value ? "Change confirmed by cable." : "Cable reported a different value."
          } else { settingNote = "Received \(settings.count) settings." }
          record("Read \(key.label) = \(value) • " + (results[key] ?? settingNote))
        } else {
          settings[key] = nil
          if key == .brightness { brightness = nil }
          settingNote = "Unavailable setting • \(key.label)"
          let status = props.first(where: { $0.key == key })?.status
          if retryRead(key, reason: status.map { $0 == 0 ? "Format" : "Status " + String($0) } ?? "Missing") { return }
        }
      }
      nextSetting()
    } catch {
      if authorized {
        rejectedPackets += 1
        if id == "001B" { wire[id] = nil }
        let reason: String
        switch error as? SessionError {
        case .duplicate: reason = "duplicate counter"
        case .older: reason = "older counter"
        case .shortPacket: reason = "short envelope"
        case .verification: reason = "authentication tag"
        case .envelope: reason = "invalid MIoT envelope"
        case .crypto: reason = "cipher error"
        default: reason = "fragment order or framing"
        }
        packetStats["Discarded " + reason, default: 0] += 1
        detail += " • " + reason
        record("Discarded \(id) packet • \(detail) • bytes \(data.count) • pending \(pendingOp == nil ? "none" : String(tid))")
        return
      }
      fail("Login failed. Check the device token and reconnect.")
    }
  }
  private func update(_ fields: [SpecFrame.Result], counter: Int) {
    guard authorized else { return }
    let now = Date()
    expireReadings(at: now)
    let tick = elapsedSeconds
    var power = [Int: String]()
    for field in fields where field.status == 0 {
      if let previous = newest[field.key], counter <= previous {
        packetStats["Superseded property", default:0] += 1
        continue
      }
      if !Property.settings.contains(field.key) { inspect(field) }
      if let value = field.settingValue {
        newest[field.key] = counter
        store(field.key,value)
        if field.key == .interval && value == 0 { record("Rotation off reported by cable") }
        settings[field.key] = value
        if field.key == .brightness { brightness = value }
      }
      guard field.key.service == 2 else { continue }
      if field.key.id == 9, let text = field.string, let devices = CablePower.usb(text) {
        newest[field.key] = counter
        for i in 0..<2 {
          sockets[i].identify(devices[i], counter: counter, now: now)
        }
        packetStats["Verified USB reports", default:0] += 1
      }
      if [5, 6, 12].contains(field.key.id), let text = field.string, text.utf8.count <= 512 {
        power[field.key.id] = text
      }
    }
    guard !power.isEmpty else { return }
    readings.merge(power) { _, next in next }
    if let raw = power[5], let packet = CablePower(raw), let port = packet.input {
      newest[Property(2,5)] = counter
      for i in 0..<2 {
        if let previous = sockets[i].attached, previous != packet.attached(i) {
          rolling = RollingPower()
          powerRatio = nil
        }
        sockets[i].observe(packet, index:i, counter:counter, now:now)
      }
      if battery.contains(where: { $0 != nil }) { packetStats["Battery reports",default:0] += 1 }
      inputTime = now
      inputTick = tick
      input = port
    }
    var decoded = power[12].flatMap { CablePower($0)?.outputs(at: now) }
    if decoded == nil, power[12] == nil { decoded = Sample.decodePower(power[6]) }
    if var sample = decoded, counter > (newest[Property(2,12)] ?? -1) {
      newest[Property(2,12)] = counter
      if let time = inputTick, tick - time <= 2 { sample.input = input }
      let ids = usb
      var first = sample.one, second = sample.two
      first.factor = factors[0]
      second.factor = factors[1]
      sample = Sample(time:now,one:first,two:second,input:sample.input,elapsed:tick,device1:ids[0],device2:ids[1])
      if let previous = live.samples.last {
        let dt = sample.interval(after:previous)
        if dt > 2 { record(String(format:"Output gap %.2f s • ",dt) + (dt > 5 ? "excluded" : "estimated")) }
      }
      outputCount += 1
      if outputCount == 1 || outputCount % 60 == 0 || output == nil {
        record("Output stream active • sample \(outputCount)")
      }
      rolling.add(sample)
      powerRatio = rolling.values(at: now)
      output = sample
      live.add(sample)
      archive.isLive = true
      archive.add(sample)
      if archive.samples.count >= 3600 && checkpoint() {
        archive = Session()
        archive.isLive = true
        archive.add(sample)
      } else if now.timeIntervalSince(lastSave) >= 30 { checkpoint() }
      if live.samples.count > 3600 { live.samples.removeFirst() }
      access = "Authenticated · output at " + now.formatted(date: .omitted, time: .standard)
    }
  }
  private func request(_ op: Int, _ body: Bytes) {
    guard authorized, !busy, secure != nil else { return }
    do {
      tid = tid % 65534 + 1
      var frame = word(0x2000 + 5 + body.count)
      frame += word(tid)
      frame.append(UInt8(op))
      frame += body
      guard let bytes = try secure?.send(frame) else { return }
      var channel = wire["001A"] ?? Channel()
      let header = try channel.begin(0, bytes)
      wire["001A"] = channel
      requestStart = Date()
      record("#\(tid) " + (op == 0 ? "Write " : "Read ") + (target?.label ?? "power and brightness"))
      pendingOp = op
      busy = true
      watchdog("MIoT request")
      write("001A", header)
    } catch { fail("Channel busy or counter exhausted. Reconnect.") }
  }
  func readBrightness() { readSetting(.brightness) }
  func retrySetting(_ key: Property) {
    guard authorized, !busy, Property.settings.contains(key) else { return }
    readSetting(key)
  }
  private func readSetting(_ key: Property, retry: Bool = false) {
    target = key
    retrying = retry
    results[key] = retry ? "Retrying" : (expected == nil ? "Reading" : "Checking")
    var body: Bytes = [1, UInt8(key.service), UInt8(key.id), 0]
    if retry && (key == .lock || key == .page) {
      record("Compact property read • " + key.label)
    } else { body += [1,16,0] }
    request(2, body)
  }
  func loadSettings() {
    guard authorized else { return }
    background?.invalidate()
    if busy {
      if reads.isEmpty { deferredSettings = true }
      return
    }
    reads = automaticKeys()
    nextSetting()
  }
  private func nextSetting() {
    expected = nil
    target = nil
    if deferredSettings {
      deferredSettings = false
      reads = automaticKeys()
    }
    if !reads.isEmpty { readSetting(reads.removeFirst()) }
    else if settings.count > 1 && settingNote.hasPrefix("Received") {
      settingNote = "Available settings · " + String(settings.count) + " of 10"
    }
  }
  func refresh() {
    guard !busy else { return }
    target = nil
    request(2, [4, 2, 2, 0, 2, 5, 0, 2, 6, 0, 2, 12, 0])
  }
  func setBrightness(_ percent: Int) { apply(.brightness, percent) }
  func apply(_ key: Property, _ value: Int) {
    guard authorized, !busy, let current = settings[key], value != current,
          key.allowed(value), key != .brightness || value >= 10 else { return }
    target = key
    expected = value
    results[key] = "Applying"
    settings[key] = nil
    settingNote = "Waiting for confirmation…"
    record("Apply \(key.label) = \(value)")
    request(0, [1, UInt8(key.service), UInt8(key.id), 0, 1, 16, UInt8(value)])
  }

  func listen(_ item: Nearby) {
    guard scanning, selected == nil, listening == nil, item.beacon?.matches == true else { return }
    capture = Capture()
    listening = item.id
    wanted = nil
    reconnectID = nil
    devices = [item]
    capture.event("Listening for advertisements")
    state("Listening · advertisements")
  }
  private func snapshot(_ id: String) {
    guard let p = selected?.peripheral, connected, listening == p.identifier,
      let c = observeChars[id], c.properties.contains(.read),
      pendingReads.insert(id).inserted
    else { return }
    capture.event("Read requested " + id)
    p.readValue(for: c)
  }
  func mark(_ load: String) {
    guard listening != nil, Capture.loads.contains(load) else { return }
    capture.load = load
    capture.event("Load marked")
    updates &+= 1
    snapshot("Vendor")
    snapshot("0005")
  }
}
