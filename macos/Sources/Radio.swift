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
  @Published var access = "No authenticated session"
  @Published var busy = false
  @Published var authorized = false
  @Published var hasKey = false
  @Published var readings = [Int: String]()
  @Published var brightness: Int?
  @Published var live = Session()
  @Published private(set) var input: Port?
  @Published private(set) var output: Sample?
  private var inputTime: Date?
  private var freshness: Timer?
  func expireReadings(at now: Date) {
    if let time = inputTime, now.timeIntervalSince(time) >= 15 {
      input = nil
      inputTime = nil
    }
    if let sample = output, now.timeIntervalSince(sample.time) >= 15 { output = nil }
  }
  @Published var sampling = false
  private var pendingKey: Bytes?
  private var login: Login?
  private var secure: SecureLink?
  private var chars = [String: CBCharacteristic]()
  private var subscriptions = Set<String>()
  private var wire = [String: Channel]()
  private var queue = [(CBCharacteristic, Data)]()
  private var deadline: Timer?
  private var poll: Timer?
  private var tid = 0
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
    var lines = ["Cuktech • C2C615U", status, "Firmware " + firmware]
    if let b = selected?.beacon {
      lines.append("Product \(b.product) • v\(b.version) • \(b.auth) • registered \(b.registered)")
    }
    for key in services.keys.sorted() { lines += [key] + (services[key] ?? []) }
    lines.append(access)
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
    if wanted == item.id && selected == nil { connect(item) }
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
    poll?.invalidate()
    freshness?.invalidate()
    freshness = nil
    input = nil
    inputTime = nil
    output = nil
    pendingKey = nil
    login = nil
    secure = nil
    authorized = false
    busy = false
    sampling = false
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
    access = message
    record(message)
    if connected { status = "Connected · read only" }
  }
  private func watchdog(_ stage: String) {
    deadline?.invalidate()
    deadline = Timer.scheduledTimer(withTimeInterval: 15, repeats: false) { [weak self] _ in
      guard let self else { return }
      if self.authorized, self.pendingOp == 2 {
        self.busy = false
        self.pendingOp = nil
        self.wire["001A"] = nil
        self.sampling = false
        self.poll?.invalidate()
        self.record("Read timed out. Still listening for power updates.")
        return
      }
      self.fail(stage + " timed out. Reconnect to retry.")
    }
  }
  func forget() {
    guard let id = selected?.id else { return }
    if Vault.forget(id) {
      hasKey = false
      reconnectID = nil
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
    pendingKey = remember ? secret : nil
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
          authorized = true
          busy = false
          access = "Authenticated"
          state("Authenticated · Standard")
          if let token = pendingKey {
            hasKey = Vault.save(token, id)
            if hasKey { reconnectID = id } else { record("Keychain unavailable. Session only.") }
          }
          pendingKey = nil
          freshness = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            self?.expireReadings(at: Date())
          }
          // Power arrives independently. Only ask for display brightness at startup.
          request(2, [1, 2, 2, 0, 1, 16, 0])
        }
        return
      }
      guard secure != nil, id == "001A" || id == "001B" else { return }
      var channel = wire[id] ?? Channel()
      let output = try channel.receive(data)
      wire[id] = channel
      for part in output.writes { write(id, part) }
      guard let encrypted = output.message, let frame = try secure?.read(encrypted) else { return }
      if frame.opcode == 4 {
        if frame.version == 2, let fields = frame.properties() { update(fields) }
        return
      }
      if frame.opcode == 7 { return }
      guard frame.transaction == tid, let op = pendingOp else { return }
      guard frame.version == 2, frame.opcode == op + 1 else {
        fail("Unexpected MIoT version or reply")
        return
      }
      deadline?.invalidate()
      pendingOp = nil
      busy = false
      if op == 0 {
        let ok = frame.body == [1, 2, 2, 0, 0, 0]
        record(
          ok ? "Brightness acknowledged. Reading back." : "Brightness unconfirmed. Reading back.")
        refresh()
        return
      }
      guard let props = frame.properties() else {
        record("Unsupported read response. Still listening for power updates.")
        return
      }
      update(props)
    } catch {
      fail(
        authorized
          ? "Invalid or unverifiable device reply. Reconnect."
          : "Login failed. Check the device token and reconnect.")
    }
  }
  private func update(_ fields: [SpecFrame.Result]) {
    guard authorized else { return }
    let now = Date()
    expireReadings(at: now)
    var power = [Int: String]()
    for field in fields where field.key.service == 2 && field.status == 0 {
      if field.key.id == 2, field.type == 1, field.bytes.count == 1, field.bytes[0] <= 100 {
        brightness = Int(field.bytes[0])
      }
      if [5, 6, 12].contains(field.key.id), let text = field.string, text.utf8.count <= 512 {
        power[field.key.id] = text
      }
    }
    guard !power.isEmpty else { return }
    readings.merge(power) { _, next in next }
    if let raw = power[5], let port = CablePower(raw)?.input {
      inputTime = now
      input = port
    }
    var decoded = power[12].flatMap { CablePower($0)?.outputs(at: now) }
    if decoded == nil, power[12] == nil { decoded = Sample.decodePower(power[6]) }
    if var sample = decoded {
      if let time = inputTime, abs(now.timeIntervalSince(time)) <= 2 { sample.input = input }
      if live.samples.isEmpty { record("First output measurement received") }
      output = sample
      live.add(sample)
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
      pendingOp = op
      busy = true
      watchdog("MIoT request")
      write("001A", header)
    } catch { fail("Channel busy or counter exhausted. Reconnect.") }
  }
  func refresh() { request(2, [4, 2, 2, 0, 2, 5, 0, 2, 6, 0, 2, 12, 0]) }
  func setBrightness(_ percent: Int) {
    guard brightness != nil, (10...100).contains(percent) else { return }
    request(0, [1, 2, 2, 0, 1, 16, UInt8(percent)])
  }
  func togglePolling() {
    guard authorized else { return }
    sampling.toggle()
    poll?.invalidate()
    if sampling {
      refresh()
      poll = Timer.scheduledTimer(withTimeInterval: 2, repeats: true) { [weak self] _ in
        self?.refresh()
      }
    }
  }

  func listen(_ item: Nearby) {
    guard scanning, selected == nil, listening == nil, item.beacon?.matches == true else { return }
    capture = Capture()
    listening = item.id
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
