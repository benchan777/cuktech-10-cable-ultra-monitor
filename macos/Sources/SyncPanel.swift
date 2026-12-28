import UserNotifications
import Security
import Network
import SwiftUI

extension Studio: LocalLibrary {
  var protectedIDs: Set<UUID> {
    var ids = Set(radio?.segments ?? [])
    if let current = radio?.activeArchive { ids.insert(current) }
    let marker = UserDefaults.standard.stringArray(forKey: "unfinishedRecording.v1") ?? []
    ids.formUnion(marker.dropFirst().compactMap(UUID.init(uuidString:)))
    return ids
  }
  var sealedSegments:Set<UUID> {
    let protected = protectedIDs
    return Set(history.filter { protected.contains($0.id) && $0.count == 3600 && $0.id != radio?.activeArchive }.map(\.id))
  }
  func locked(_ id: UUID) -> Bool { merging || protectedIDs.contains(id) }
  func savedPart(_ id: UUID) -> Int { recordingNames.savedPart(id) }
  func savePart(_ number:Int, _ id:UUID) {
    objectWillChange.send()
    libraryResults.invalidate()
    recordingNames.savePart(number,for:id)
  }
  func title(_ id: UUID) -> String { recordingNames.name(id) ?? "" }
  func setTitle(_ text: String, _ id: UUID) {
    objectWillChange.send()
    libraryResults.invalidate()
    recordingNames.set(text, for: id)
  }
  func install(_ s: Session) async throws {
    try checkedSync(!locked(s.id) && !history.contains { $0.id == s.id })
    let header: SessionHeader = try await withCheckedThrowingContinuation { c in
      io.async { [store] in c.resume(with: Result { try store.save(s) }) }
    }
    history.append(header)
    history.sort(by: SessionHeader.before)
  }
  func erase(_ id: UUID) async throws {
    try checkedSync(!locked(id))
    try await withCheckedThrowingContinuation { (c: CheckedContinuation<Void, Error>) in
      io.async { [store] in c.resume(with: Result { try store.delete(id) }) }
    }
    history.removeAll { $0.id == id }
    setTitle("", id)
  }
}

private struct Secrets: Codable {
  var password: String
  var device: String
  static func query(_ d: Destination) -> [String: Any] {
    [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: "local.current.CableMonitor.FileStation",
      kSecAttrAccount as String: d.identity + "." + d.pin,
    ]
  }
  // Security.framework can block while the system keychain is busy.
  static func read(_ destination: Destination) async throws -> Secrets {
    try await Task.detached(priority:.utility) { try load(destination) }.value
  }
  func store(_ destination: Destination) async throws {
    try await Task.detached(priority:.utility) { try save(destination) }.value
  }
  private static func load(_ d: Destination) throws -> Secrets {
    var q = query(d)
    q[kSecReturnData as String] = true
    var result: CFTypeRef?
    guard SecItemCopyMatching(q as CFDictionary, &result) == errSecSuccess,
      let data = result as? Data
    else { throw SyncFailure("Keychain unavailable. Check access or test the connection again.") }
    return try JSONDecoder().decode(Self.self, from: data)
  }
  private func save(_ d: Destination) throws {
    var q = Self.query(d)
    let values = [kSecValueData as String: try JSONEncoder().encode(self)]
    let status = SecItemUpdate(q as CFDictionary, values as CFDictionary)
    if status == errSecSuccess { return }
    q[kSecValueData as String] = values[kSecValueData as String]
    q[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
    try checkedSync(
      status == errSecItemNotFound && SecItemAdd(q as CFDictionary, nil) == errSecSuccess,
      "Could not save the connection to Keychain.")
  }
  static func forget(_ d: Destination) throws {
    let status = SecItemDelete(query(d) as CFDictionary)
    try checkedSync(
      status == errSecSuccess || status == errSecItemNotFound, "Could not remove the Keychain item."
    )
  }
}

final class MacSync: ObservableObject {
  @Published private(set) var needsSignIn = UserDefaults.standard.bool(forKey: "nas.reauth")
  private func signInNeeded(_ value: Bool) {
    guard needsSignIn != value else { return }
    needsSignIn = value
    prefs.set(value, forKey: "nas.reauth")
    let center = UNUserNotificationCenter.current()
    let id = "nas.signin"
    guard value else {
      center.removePendingNotificationRequests(withIdentifiers: [id])
      center.removeDeliveredNotifications(withIdentifiers: [id])
      return
    }
    let content = UNMutableNotificationContent()
    content.title = "NAS sign-in required"
    content.body = "Recording sync paused. Open sync settings to sign in again."
    center.add(UNNotificationRequest(identifier: id, content: content, trigger: nil)) { _ in }
  }
  private func offerAlerts() {
    UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _,_ in }
  }

  @Published private(set) var recent = [SyncEvent]()
  func clearHistory() {
    SyncJournal(dest.identity).clear()
    recent = []
  }
  @Published var dest: Destination
  @Published var busy = false
  @Published var status = ""
  @Published var cleanupResult: MetadataCleanup?
  @Published var testFailed = false
  @Published var saved: Bool
  @Published var enabled: Bool { didSet { prefs.set(enabled, forKey: "nas.enabled") } }
  @Published var trusted: Bool { didSet { prefs.set(trusted, forKey: "nas.trusted") } }
  @Published var automatic: Bool { didSet { prefs.set(automatic, forKey: "nas.automatic") } }
  @Published var last: Date? { didSet { prefs.set(last, forKey: "nas.last") } }
  @Published var preview = ""
  @Published var pending = 0
  @Published var transferring: UUID?
  @Published var failed: UUID?
  private var queued = false
  func badge(_ entry: SessionHeader, active:Bool) -> (String,String) {
    if active && (entry.count != 3600 || entry.id == studio?.radio?.activeArchive) {
      return ("clock","Waiting for recording to finish")
    }
    if transferring == entry.id { return ("arrow.triangle.2.circlepath","Syncing") }
    if failed == entry.id { return ("exclamationmark.icloud","Sync failed") }
    if !ledger.pending(entry) { return ("checkmark.icloud","Synced") }
    if testFailed && failed == nil && !busy { return ("exclamationmark.icloud","Sync failed") }
    return ("icloud.and.arrow.up","Pending sync")
  }
  weak var studio: Studio?
  let prefs = UserDefaults.standard
  var ledger: SyncLedger { SyncLedger(dest.identity) }
  private var timer: Task<Void, Never>?
  private let pathMonitor = NWPathMonitor()
  private var cached: (Station,RevisionFolder)?
  private var checking = false
  private var generation = 0
  private var nextCheck = Date.distantPast
  private var retryAt = Date.distantPast
  private var backoff = 5.0
  private var watching: Bool { automatic && enabled && trusted }

  @MainActor func restartChecks() {
    retryAt = .distantPast
    nextCheck = .distantPast
    poll()
  }

  private func retire() {
    generation += 1
    if let client = cached?.0 { Task { await client.close() } }
    cached = nil
  }

  private func delayChecks() {
    retryAt = Date().addingTimeInterval(backoff)
    backoff = min(300,backoff * 2)
  }

  @MainActor private func scheduleCheck() {
    timer?.cancel()
    timer = nil
    guard watching, !checking, !busy, studio != nil else { return }
    let delay = max(1, max(nextCheck,retryAt).timeIntervalSinceNow)
    timer = Task { @MainActor [weak self] in
      do { try await Task.sleep(for: .seconds(delay)) } catch { return }
      self?.timer = nil
      self?.poll()
    }
  }

  @MainActor private func poll() {
    defer { scheduleCheck() }
    guard watching else {
      if cached != nil { retire() }
      return
    }
    guard let studio, !busy, !checking, !studio.merging,
          Date() >= retryAt, Date() >= nextCheck else { return }
    let minimized = !NSApp.windows.contains { $0.isVisible && !$0.isMiniaturized && $0.title == "Cuktech" }
    nextCheck = Date().addingTimeInterval(revisionInterval(recordings:studio.page == .history,minimized:minimized))
    guard let pair = cached else { autoRun(); return }
    cached = nil
    checking = true
    let epoch = generation
    let started = Date()
    Task { @MainActor in
      let changed = try? await pair.1.needsSync()
      checking = false
      defer { scheduleCheck() }
      guard epoch == generation, watching, !busy else { await pair.0.close(); return }
      guard let changed else {
        recent = SyncJournal(dest.identity).append(start:started,automatic:true,counts:SyncCounts(),issue:.check)
        testFailed = true
        status = "Could not check the NAS for updates. Sync will retry automatically."
        delayChecks()
        await pair.0.close()
        return
      }
      cached = pair
      backoff = 5
      if changed || pending > 0 { autoRun() }
    }
  }
  private var scheduled: DispatchWorkItem?
  init() {
    let p = UserDefaults.standard
    let d = p.data(forKey: "nas.destination").flatMap {
      try? JSONDecoder().decode(Destination.self, from: $0)
    }
    dest = d ?? Destination()
    saved = d != nil
    enabled = d != nil && p.bool(forKey: "nas.enabled")
    automatic = p.bool(forKey: "nas.automatic")
    trusted = p.bool(forKey: "nas.trusted")
    last = p.object(forKey: "nas.last") as? Date
    if let d { recent = SyncJournal(d.identity).read() }
  }
  @MainActor func start(_ studio: Studio) {
    guard self.studio == nil else { return }
    self.studio = studio
    studio.radio?.deviceNameChanged = { [weak self] in self?.changed() }
    if enabled { offerAlerts() }
    pathMonitor.pathUpdateHandler = { [weak self] path in
      if path.status == .satisfied { Task { @MainActor in self?.restartChecks() } }
    }
    pathMonitor.start(queue: .main)
    restartChecks()
    changed()
  }
  @MainActor func autoRun() {
    guard watching, Date() >= retryAt else { return }
    if busy { queued = true; return }
    if studio?.merging == true { changed(); return }
    run(background:true)
  }
  func renamed(_ id: UUID) {
    if enabled {
      ledger.renamed(id.uuidString.lowercased())
      changed()
    }
  }
  func changed() {
    guard enabled else { return }
    scheduled?.cancel()
    let work = DispatchWorkItem { [weak self] in
      Task { @MainActor in
        guard let self else { return }
        self.refresh()
        if self.pending > 0 { self.autoRun() }
      }
    }
    scheduled = work
    DispatchQueue.main.asyncAfter(deadline: .now() + 3, execute: work)
  }
  @MainActor func refresh() {
    guard enabled, let studio else {
      pending = 0
      return
    }
    let state = ledger
    let locked = studio.protectedIDs.subtracting(studio.sealedSegments)
    pending =
      state.pendingProducts + studio.history.filter {
        !locked.contains($0.id) && state.pending($0)
      }.count + state.ids("delete.").filter { state.value("delete." + $0) == "pending" }.count
  }
  @MainActor func perform(_ work: @escaping @MainActor () async throws -> Void) {
    guard !busy else { return }
    testFailed = false
    failed = nil
    busy = true
    status = "Connecting…"
    studio?.objectWillChange.send()
    Task {
      defer {
        if testFailed { failed = transferring }
        transferring = nil
        busy = false
        studio?.libraryResults.invalidate()
        scheduleCheck()
        studio?.objectWillChange.send()
        refresh()
        if queued && pending > 0 { changed() }
        queued = false
      }
      do { try await work() } catch let error as Station.LoginFailure {
        testFailed = true
        if enabled && trusted { signInNeeded(true) }
        trusted = false
        switch error.code {
        case 400: status = "DSM rejected the username or password (400)."
        case 403, 406:
          status =
            "DSM still requires two-factor authentication (\(error.code)). Try a fresh six-digit authenticator code."
        case 404:
          status =
            "DSM rejected the verification code (404). Check the authenticator clock and use a new code."
        case 407:
          status = "DSM blocked this IP address (407). Check DSM security settings before retrying."
        default: status = "DSM rejected sign-in (\(error.code)). Check the account in DSM."
        }
      } catch {
        testFailed = true
        status = status + " — " + error.localizedDescription
      }
    }
  }
  @MainActor func retrieve() {
    guard !busy else { return }
    preview = ""
    let target = dest.cleanedEndpoint()
    do { _ = try target.endpoint() } catch {
      testFailed = true
      status = "Certificate request did not start. " + error.localizedDescription
      return
    }
    dest = target
    perform {
      self.status = "Retrieving the NAS certificate…"
      let hash = try await Station(target, preview: true).certificate()
      let current = self.dest.cleanedEndpoint()
      guard target.ip == current.ip, target.port == current.port else {
        throw SyncFailure("Address changed. Retrieve the certificate again.")
      }
      self.preview = hash
      self.status = "Compare with the certificate in DSM before trusting it."
    }
  }
  @MainActor func startTest(password: String, code: String, remember: Bool) -> Bool {
    guard !busy else { return false }
    let clean = dest.cleaned()
    let otp = code.trimmingCharacters(in: .whitespacesAndNewlines)
    do { try clean.validateTest(password: password, code: otp) } catch {
      testFailed = true
      status = "Test did not start. " + error.localizedDescription
      return false
    }
    guard let studio, !studio.merging else {
      testFailed = true
      status = "Test did not start. Wait for the recording operation to finish."
      return false
    }
    dest = clean
    run(password: password, code: otp, test: true, remember: remember)
    return true
  }

  @MainActor func run(
    password: String = "", code: String = "", test: Bool = false, remember: Bool = false, cleanup: Bool = false, background: Bool = false
  ) {
    guard !cleanup || enabled else { return }
    guard let studio, !studio.merging else {
      status = "Wait for the recording operation to finish."
      return
    }
    perform { [self] in
      let destination = dest
      let started = Date()
      let report = SyncProgress()
      var problem: SyncEvent.Issue?
      defer {
        studio.radio?.reloadDeviceNames()
        if !test && destination == dest {
          recent = SyncJournal(destination.identity).append(start:started,automatic:background,counts:report.counts,issue:problem)
        }
      }
      do {
        var secret = saved ? try await Secrets.read(destination) : Secrets(password: password, device: "")
        guard dest == destination else { throw SyncFailure("The sync destination changed. Try again.") }
        if !trusted || !code.isEmpty { secret.device = "" }
        try checkedSync(
          !secret.password.isEmpty
            && (!secret.device.isEmpty
              || code.range(of: "^[0-9]{6}$", options: .regularExpression) != nil),
          "Enter your DSM password and a fresh six-digit code.")
        let progress: @MainActor (String) -> Void = { [weak self] step in self?.status = step + "…" }
        status = "Connecting to DSM and checking File Station support…"
        generation += 1
        let retained = !test && code.isEmpty && watching ? cached : nil
        if retained == nil { retire() }
        cached = nil
        let client = try retained?.0 ?? Station(dest)
        let folder = retained?.1 ?? RevisionFolder(client)
        do {
          let did = retained != nil ? "" : try await client.open(
            secret.password, otp: code, device: secret.device, enroll: !test && secret.device.isEmpty,
            progress: progress)
          if test {
            try await client.test(progress: progress)
            if remember {
              status = "Connection verified. Saving to Keychain…"
              try await secret.store(destination)
              prefs.set(try JSONEncoder().encode(dest), forKey: "nas.destination")
              saved = true
            }
            let stamp = Date().formatted(date: .omitted, time: .standard)
            status =
              "Test passed at " + stamp
              + ". Sign-in, folder access, upload, download and cleanup verified. "
              + (remember
                ? "Connection saved. Enter a fresh code to enable sync." : "Connection not saved.")
          } else {
            if !did.isEmpty { secret.device = did }
            if secret.device.isEmpty || !did.isEmpty { try await secret.store(destination) }
            trusted = !secret.device.isEmpty
            signInNeeded(false)
            if !enabled {
              automatic = true
              offerAlerts()
            }
            enabled = true
            studio.objectWillChange.send()
            status = "Syncing completed recordings…"
            try await folder.exchange { remote in
              try await ledger.run(remote, studio, sealed: studio.sealedSegments, deferCompaction: cleanup, report:report) { self.transferring = $0 }
            }
            if cleanup {
              status = "Cleaning up NAS metadata…"
              var result: MetadataCleanup?
              try await folder.exchange { remote in
                result = try await ledger.cleanup(remote)
              }
              cleanupResult = result
            }
            retryAt = .distantPast
            backoff = 5
            last = Date()
            status =
              trusted ? "Sync complete." : "Sync complete. DSM requires a new code for each sync."
          }
        } catch {
          if !test { delayChecks() }
          await client.close()
          throw error
        }
        if watching && !test && !cleanup {
          cached = (client,folder)
        } else { await client.close() }
      } catch {
        switch error {
        case is Station.LoginFailure: problem = .login
        case is URLError: problem = .network
        case is SyncFailure, is CocoaError: problem = .files
        default: problem = .other
        }
        throw error
      }
    }
  }
  @MainActor func stop(forget: Bool) {
    perform { [self] in
      let destination = dest
      status = "Updating Keychain…"
      if forget {
        try await Task.detached(priority:.utility) { try Secrets.forget(destination) }.value
        prefs.removeObject(forKey: "nas.destination")
        saved = false
        dest = Destination()
        last = nil
      } else {
        var s = try await Secrets.read(destination)
        s.device = ""
        try await s.store(destination)
      }
      SyncJournal(destination.identity).clear()
      recent = []
      trusted = false
      automatic = false
      signInNeeded(false)
      enabled = false
      timer?.cancel()
      timer = nil
      retire()
      pending = 0
      failed = nil
      testFailed = false
      status = "Sync off. Recordings kept."
    }
  }
}

// Normalize pasted text before SwiftUI can show an empty trailing line.
extension Binding where Value == String {
  fileprivate var nasLine: Binding<String> {
    Binding(
      get: { wrappedValue },
      set: { value in
        let line = Destination.singleLine(value)
        if line.isEmpty && !value.isEmpty { return }
        wrappedValue = line
      })
  }
}

struct SyncPanel: View {
  @ObservedObject var model: MacSync
  @State private var password = ""
  @State private var code = ""
  @State private var remember = false
  @State private var confirm = false
  @State private var clean = false
  @State private var forget = false
  @AppStorage("nas.private") private var hideDetails = true
  @AppStorage("nas.expanded") private var expanded = true
  private let intervals = "Checks every 5 seconds in Recordings, 30 seconds elsewhere and 60 seconds when minimized."

  private func lastSynced(_ date: Date?) -> String {
    guard let date else { return "Never" }
    let clock = date.formatted(date: .omitted, time: .shortened)
    if Calendar.current.isDateInToday(date) { return "Today at " + clock }
    if Calendar.current.isDateInYesterday(date) { return "Yesterday at " + clock }
    return date.formatted(date: .abbreviated, time: .shortened)
  }

  @ViewBuilder private var syncState: some View {
    if model.busy {
      Label(model.enabled ? "Syncing…" : "Connecting…", systemImage: "arrow.triangle.2.circlepath")
        .symbolEffect(.rotate, options: .repeating).foregroundStyle(Color.accentColor)
    } else if model.needsSignIn || (model.enabled && !model.trusted) {
      Label("Sign-in required", systemImage: "key.fill").foregroundStyle(.orange)
    } else if model.testFailed {
      Label(model.enabled ? "Sync failed" : "Connection failed", systemImage: "exclamationmark.triangle.fill")
        .foregroundStyle(.red)
    } else if !model.enabled {
      Label("Sync off", systemImage: "icloud.slash").foregroundStyle(.secondary)
    } else if model.pending > 0 {
      Label("\(model.pending) pending", systemImage: "clock").foregroundStyle(.orange)
    } else if model.last != nil {
      Label("Up to date", systemImage: "checkmark.circle").foregroundStyle(.green)
    } else {
      Label("Awaiting first sync", systemImage: "clock").foregroundStyle(.secondary)
    }
  }

  private func detail(_ label: String, _ value: String) -> some View {
    GridRow {
      Text(label).foregroundStyle(.secondary).fixedSize()
      Text(value).textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
    }
  }

  var body: some View {
    DisclosureGroup(isExpanded: $expanded) {
      VStack(alignment: .leading, spacing: 12) {
        if model.needsSignIn {
          Text("Recording sync paused. Enter a fresh code and choose Sync now. If your password changed, forget the connection and set it up again.").foregroundStyle(.orange)
        }
        if model.saved {
          Toggle("Hide connection details",isOn:$hideDetails).toggleStyle(SettingsSwitchStyle())
          Grid(alignment: .leading, horizontalSpacing: 24, verticalSpacing: 8) {
            if !hideDetails {
              detail("Server", model.dest.ip + ":" + model.dest.port)
              detail("Folder", model.dest.folder)
              detail("DSM account", model.dest.user)
            }
            if model.enabled { detail("Last synced", lastSynced(model.last)) }
          }
          RecentSyncs(model:model)
        } else {
          setup
        }
        if !model.trusted {
          SecureField("Six-digit authenticator code", text: $code.nasLine).frame(maxWidth: 300)
          Text("Use a fresh code for each sign-in. Codes are never saved.").font(.caption)
        }
        if model.saved {
          controls
        } else {
          Toggle("Remember connection in Keychain", isOn: $remember)
            .toggleStyle(SettingsSwitchStyle())
          Text(
            "Test creates, verifies and deletes a temporary file. Remember this connection to enable sync."
          ).font(.caption)
          Button("Test connection") {
            if model.startTest(password: password, code: code, remember: remember) {
              code = ""
              password = ""
            }
          }.buttonStyle(.glassProminent)
        }
        if !model.status.isEmpty && model.status != "Sync complete." && (!model.busy || !model.enabled) {
          HStack(alignment: .firstTextBaseline) {
            if model.busy {
              ProgressView().controlSize(.small)
            } else if model.testFailed {
              Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
            } else if model.status.hasPrefix("Test passed") {
              Image(systemName: "checkmark.circle.fill").foregroundStyle(.green)
            }
            Text(model.status).font(.callout).textSelection(.enabled)
          }
        }
      }.textFieldStyle(.roundedBorder).disabled(model.busy).frame(maxWidth: .infinity, alignment: .leading).padding(.top, 10)
    } label: {
      HStack {
        SettingsText("Synology File Station")
        Spacer()
        syncState
      }
    }
  }
  private var setup: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack {
        TextField("NAS IPv4 address", text: $model.dest.ip.nasLine)
        TextField("HTTPS port", text: $model.dest.port.nasLine).frame(width: 96)
      }
      .onChange(of: model.dest.cleanedEndpoint().ip + ":" + model.dest.cleanedEndpoint().port) {
        if !model.dest.pin.isEmpty { model.dest.pin = "" }
        if !model.preview.isEmpty { model.preview = "" }
      }
      TextField(
        "File Station folder, e.g. /home/Custom App Storage/Cuktech 10 Ultra Cable",
        text: $model.dest.folder.nasLine)
      HStack {
        TextField("Certificate SHA-256 (optional)", text: $model.dest.pin.nasLine)
        Button("Retrieve certificate") { model.retrieve() }
      }
      Text(
        "Leave blank for macOS HTTPS validation. Verify a fingerprint independently before using it."
      ).font(.caption)
      if !model.preview.isEmpty {
        Text(model.preview).font(.system(.caption, design: .monospaced)).textSelection(.enabled)
        Button("I verified this fingerprint") {
          model.dest.pin = model.preview
          model.preview = ""
          model.status = ""
        }
      }
      TextField("DSM username", text: $model.dest.user.nasLine)
      SecureField("DSM password", text: $password)
    }
  }
  private var controls: some View {
    VStack(alignment: .leading, spacing: 10) {
      if model.enabled {
        Divider()
        HStack {
          VStack(alignment: .leading, spacing: 4) {
            SettingsText("Automatic sync").font(.headline)
            HStack(spacing: 5) {
              SettingsText("Automatically sync recordings, titles, device names and deletions.").foregroundStyle(.secondary)
              Image(systemName: "info.circle").foregroundStyle(.secondary)
                .help(intervals).accessibilityLabel(intervals)
            }.font(.callout)
          }
          Spacer()
          Toggle("Automatic sync", isOn: $model.automatic)
            .labelsHidden().toggleStyle(.switch).controlSize(.small).disabled(!model.trusted)
            .onChange(of: model.automatic) { model.restartChecks() }
        }
      } else {
        Text(
          "Sync exchanges completed recordings, titles, device names and deletions. Sync Android first if it already contains recordings."
        ).font(.callout)
      }
      HStack {
        Button {
          if model.enabled {
            model.run(code: code)
            code = ""
          } else {
            confirm = true
          }
        } label: {
          Label(model.enabled ? "Sync now" : "Enable two-way sync", systemImage: "arrow.triangle.2.circlepath")
        }.buttonStyle(.glassProminent)
          .confirmationDialog(
            "Sync recordings and deletions with this folder?", isPresented: $confirm,
            titleVisibility: .visible
          ) {
            Button("Enable two-way sync") {
              model.run(code: code)
              code = ""
            }
          } message: {
            Text(
              "Automatic sync will be on by default. Deletions on one device apply to every connected device. DSM may register this Mac as a trusted device."
            )
          }
        if model.enabled {
          Button("Clean up NAS metadata") { clean = true }
            .disabled(!model.trusted && code.count != 6)
            .confirmationDialog("Clean up NAS metadata?", isPresented:$clean, titleVisibility:.visible) {
              Button("Sync and clean up") {
                model.run(code:code, cleanup:true)
                code = ""
              }
            } message: {
              Text("Sync first, including pending deletions. Then consolidate deletion markers and remove older name revisions. Current names and deletion history are kept. The other device can be offline.")
            }
            .alert(item:$model.cleanupResult) { report in
              Alert(title:Text("NAS cleanup complete"), message:Text(report.summary), dismissButton:.default(Text("Done")))
            }
          Button("Turn off sync") { model.stop(forget: false) }
        }
        Menu {
          Button("Forget connection…", role: .destructive) { forget = true }
        } label: {
          Image(systemName: "ellipsis")
        }.menuStyle(.button).menuIndicator(.hidden).buttonStyle(SettingsMenuButton(iconOnly:true))
          .controlSize(.regular).fixedSize().help("Connection options").accessibilityLabel("Connection options")
          .confirmationDialog(
            "Remove saved NAS credentials from this Mac?", isPresented: $forget,
            titleVisibility: .visible
          ) {
            Button("Forget connection", role: .destructive) { code = ""; model.stop(forget: true) }
          }
        Spacer(minLength:0)
      }
    }
  }
}

private struct RecentSyncs: View {
  @ObservedObject var model: MacSync
  @State private var more = false
  var body: some View {
    DisclosureGroup {
      VStack(alignment:.leading,spacing:8) {
        if model.recent.isEmpty { Text("No recent syncs on this Mac.").foregroundStyle(.secondary) }
        ForEach(model.recent.prefix(more ? 50 : 5)) { event in
          HStack {
            Text(event.date.formatted(date:.abbreviated,time:.standard))
            Text(event.automatic ? "Automatic" : "Manual").foregroundStyle(.secondary)
            Text(String(format:"%.1f s",event.duration)).monospacedDigit()
            Spacer()
            Text(event.result).foregroundStyle(event.issue == nil ? Color.primary : Color.orange)
          }
          if event.counts.changed {
            let c = event.counts
            Text("Uploads \(c.uploads) · Downloads \(c.downloads) · Name changes \(c.names) · Deletions \(c.deletions)")
              .font(.callout).foregroundStyle(TileInk.secondary)
          }
          Divider()
        }
        HStack {
          if model.recent.count > 5 {
            Button(more ? "Show less" : "Show more") { more.toggle() }
          }
          Spacer()
          Button("Clear History") { model.clearHistory(); more = false }
            .disabled(model.recent.isEmpty).help("Remove this Mac’s sync history only")
        }
      }.padding(.top,8)
    } label: { SettingsText("Recent syncs on this Mac") }
  }
}
