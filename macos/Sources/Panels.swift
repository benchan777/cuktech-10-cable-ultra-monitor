import AppKit
import UniformTypeIdentifiers
import SwiftUI
import UserNotifications

struct ControlsPanel: View {
  @EnvironmentObject var radio: Radio
  @EnvironmentObject var studio: Studio
  @State private var reset = false
  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      if !studio.demo && radio.authorized {
        LiveControls().environmentObject(radio)
      } else if !studio.demo {
        ContentUnavailableView(
          "Settings unavailable", systemImage: "lock",
          description: Text(
            "Reading and applying settings requires an authenticated Xiaomi session. Preview the controls in Demo."
          ))
        Text(
          "OUT1 & OUT2  •  Safe charging, UFCS\nOUT2  •  SCP\nDisplay  •  Brightness, screen lock, page and rotation interval"
        ).lineSpacing(9).card()
      } else {
        HStack(spacing: 16) {
          VStack(alignment: .leading, spacing: 16) {
            Text("OUT1").foregroundStyle(aqua).font(.headline)
            Toggle("Safe charging", isOn: $studio.controls.safe1)
            Toggle("UFCS", isOn: $studio.controls.ufcs1)
            Text("Data transfer up to 480 Mbps").foregroundStyle(TileInk.secondary)
          }.card()
          VStack(alignment: .leading, spacing: 16) {
            Text("OUT2").foregroundStyle(gold).font(.headline)
            Toggle("Safe charging", isOn: $studio.controls.safe2)
            Toggle("UFCS", isOn: $studio.controls.ufcs2)
            Toggle("SCP", isOn: $studio.controls.scp2)
          }.card()
        }
        Text(
          "Turning off UFCS may favor faster PPS on compatible phones. Xiaomi also recommends disabling SCP on some Honor phones to prioritize PPS."
        ).foregroundStyle(TileInk.secondary)
        VStack(alignment: .leading, spacing: 16) {
          Toggle("Screen display", isOn: $studio.controls.display).font(.headline)
          Divider()
          Group {
            HStack {
              Text("Brightness")
              Slider(
                value: Binding(
                  get: { Double(studio.controls.brightness) },
                  set: { studio.controls.brightness = Int($0) }), in: 10...100, step: 1)
              Text("\(studio.controls.brightness)%").monospacedDigit().frame(width: 50)
            }
            Toggle("Lock screen interface", isOn: $studio.controls.lock)
            if studio.controls.lock {
              Picker("Screen", selection: $studio.controls.page) {
                Text("Main").tag(0)
                Text("OUT1 + OUT2").tag(1)
              }.pickerStyle(.segmented)
            } else {
              Picker("Rotation interval", selection: $studio.controls.interval) {
                ForEach([2, 5, 8, 10], id: \.self) { Text("\($0)s").tag($0) }
              }.pickerStyle(.segmented)
            }
          }.disabled(!studio.controls.display)
        }.card()
        HStack {
          Button(studio.profile == nil ? "Save preset" : "Update preset") { studio.saveProfile() }
          Button("Apply preset") { if let p = studio.profile { studio.controls = p } }.disabled(
            studio.profile == nil)
          Spacer()
          Button("Reset demo settings", role: .destructive) { reset = true }
        }
        Text("Demo settings are local. The sample power curve follows a fixed pattern.")
          .foregroundStyle(TileInk.secondary)
      }
    }.toggleStyle(.switch)
      .confirmationDialog("Reset simulated controls?", isPresented: $reset) {
        Button("Reset demo", role: .destructive) { studio.controls = Controls() }
      }
  }
}
struct SessionsPanel: View {
  @EnvironmentObject var studio: Studio
  @EnvironmentObject var radio: Radio
  @State private var selected = Set<UUID>()
  @State private var pending = Set<UUID>()
  @State private var confirming = false
  private var eligible:Set<UUID> { Session.eligible(studio.history,excluding:radio.activeArchive) }
  private func request(_ ids:Set<UUID>) {
    pending = ids.intersection(eligible)
    confirming = !pending.isEmpty
  }
  var body: some View {
    let allowed = eligible
    let checked = selected.intersection(allowed)
    if studio.history.isEmpty {
      ContentUnavailableView("No saved sessions",systemImage:"clock.arrow.circlepath",description:Text("Cable recordings save automatically. Save demo sessions manually."))
    } else {
      LazyVStack(spacing:12,pinnedViews:[.sectionHeaders]) {
        Section {
          ForEach(studio.history) { entry in
            HistoryRow(entry:entry,active:!allowed.contains(entry.id),selected:Binding(
              get:{ checked.contains(entry.id) },
              set:{ on in
                if on && eligible.contains(entry.id) { selected.insert(entry.id) }
                else { selected.remove(entry.id) }
              }),remove:{ request([entry.id]) })
          }
        } header: {
          HStack(spacing:12) {
            Text("\(checked.count) selected").font(.headline).monospacedDigit()
            Spacer()
            Button("Select All") { selected = allowed }.disabled(checked == allowed)
            Button("Deselect All") { selected.removeAll() }.disabled(checked.isEmpty)
            Button(role:.destructive) { request(checked) } label: {
              Label("Delete Selected",systemImage:"trash")
            }.disabled(checked.isEmpty)
          }.padding(12).background(TileInk.header,in:RoundedRectangle(cornerRadius:16))
        }
      }.onChange(of:allowed) { _, ids in selected.formIntersection(ids) }
      .confirmationDialog("Delete \(pending.count) saved \(pending.count == 1 ? "session" : "sessions")?",isPresented:$confirming,titleVisibility:.visible) {
        Button("Delete",role:.destructive) {
          let deleting = pending.intersection(eligible)
          if !deleting.isEmpty && studio.persist(studio.history.filter { !deleting.contains($0.id) }) {
            selected.subtract(deleting)
          }
        }
        Button("Cancel",role:.cancel) {}
      } message: { Text("This permanently removes the selected recordings from this Mac.") }
    }
  }
}

struct HistoryRow: View {
  @EnvironmentObject var studio: Studio
  @EnvironmentObject var radio: Radio
  let entry:Session
  let active:Bool
  @Binding var selected:Bool
  let remove:()->Void
  @State private var expanded = false
  var body: some View {
    let title = entry.isLive == true ? entry.devices(radio.names).joined(separator:" + ") : "Demo"
    VStack(alignment:.leading,spacing:12) {
      HStack(spacing:14) {
        if active {
          Label("Recording",systemImage:"lock.fill").foregroundStyle(Ink.efficiency).fixedSize()
        } else {
          Toggle("Select " + title,isOn:$selected).toggleStyle(.checkbox).labelsHidden().accessibilityLabel("Select " + title)
        }
        VStack(alignment:.leading,spacing:4) {
          Text(title).font(.headline).lineLimit(2).help(title)
          Text(entry.samples.first?.time.formatted() ?? "—").font(.callout).foregroundStyle(TileInk.secondary)
        }
        Spacer()
        Sparkline(samples:entry.samples).frame(width:120,height:34)
        Text(number(entry.wattHours,3) + " Wh").font(.headline).monospacedDigit().foregroundStyle(Ink.output).fixedSize()
        Button("CSV") { studio.export(entry,live:entry.isLive == true) }
        if !active { Button(role:.destructive,action:remove) { Image(systemName:"trash") }.help("Delete session") }
      }
      DisclosureGroup(isExpanded:$expanded) {
        if expanded {
          VStack(spacing:12) {
            if entry.isLive == true { EnergySummary(session:entry) }
            Curve(samples:entry.samples)
          }.padding(.top,10)
        }
      } label: {
        HStack(spacing:16) {
          Text("OUT1   " + number(entry.oneWh,3) + " Wh").foregroundStyle(aqua)
          Text("OUT2   " + number(entry.twoWh,3) + " Wh").foregroundStyle(gold)
          Text("\(entry.samples.count) samples").foregroundStyle(TileInk.secondary)
        }.monospacedDigit()
      }
    }.card().overlay(RoundedRectangle(cornerRadius:20).strokeBorder(selected ? aqua : Color.clear,lineWidth:2))
  }
}


struct PreferencesPanel: View {
  @EnvironmentObject var studio: Studio
  @EnvironmentObject var radio: Radio
  @AppStorage("appearance") private var appearance = "System"
  @AppStorage("prefs.device") private var device = false
  @AppStorage("prefs.key") private var keyOpen = false
  @AppStorage("prefs.logs") private var logs = false
  @AppStorage("prefs.tools") private var showTools = false
  @AppStorage("prefs.telemetry") private var telemetry = false
  @State private var confirmForget = false
  private func section<Content:View>(_ title:String,_ icon:String,@ViewBuilder content:()->Content) -> some View {
    VStack(alignment:.leading,spacing:8) {
      HStack { Image(systemName:icon).foregroundStyle(aqua); Text(title) }.font(.title3.bold())
      VStack(alignment:.leading,spacing:11) { content() }.card()
    }
  }
  var body: some View {
    VStack(alignment:.leading,spacing:20) {
      section("Appearance","display") {
        HStack {
          ForEach(["System","Light","Dark"],id:\.self) { mode in
            Button { appearance = mode } label: {
              VStack(spacing:5) {
                Image(systemName:mode == "System" ? "circle.lefthalf.filled" : mode == "Light" ? "sun.max.fill" : "moon.fill").font(.title2)
                Text(mode)
              }.frame(maxWidth:.infinity).padding(8)
                .background(appearance == mode ? aqua.opacity(0.14) : .clear,in:RoundedRectangle(cornerRadius:12))
                .overlay(RoundedRectangle(cornerRadius:12).stroke(appearance == mode ? aqua : .clear,lineWidth:1.5))
            }.buttonStyle(.plain).accessibilityAddTraits(appearance == mode ? .isSelected : [])
          }
        }
        Text("Follows macOS settings for contrast, transparency and motion.").font(.callout).foregroundStyle(TileInk.secondary)
      }
      section("Connection","antenna.radiowaves.left.and.right") {
        Toggle("Connect to the saved cable on launch", isOn: $radio.autoLaunch)
        Divider()
        Toggle("Automatically reconnect", isOn: $radio.retry)
        Divider()
        Toggle("Notify on unexpected disconnect", isOn: $radio.alerts)
          .onChange(of: radio.alerts) { _, enabled in
            if enabled {
              UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) {
                success, _ in
                if !success {
                  DispatchQueue.main.async {
                    radio.alerts = false
                    radio.record("Notifications unavailable")
                  }
                }
              }
            }
          }

      }.toggleStyle(.switch)
      devicePanel
      section("Measurements","waveform.path.ecg") { MeasurementTools() }
      section("Advanced","wrench.and.screwdriver") {
        DisclosureGroup("Diagnostics & logs",isExpanded:$logs) {
          if logs { diagnosticsBody }
        }
        Divider()
      DisclosureGroup("Troubleshooting tools", isExpanded: $showTools) {
        VStack(alignment: .leading, spacing: 12) {
      if radio.authorized {
      VStack(alignment: .leading, spacing: 10) {
        Text("Setting checks").font(.headline)
        Text("Manual only means automatic checks are paused after repeated timeouts. Retry probes a single setting without changing it.").foregroundStyle(TileInk.secondary)
        ForEach(Property.settings, id: \.self) { key in
          HStack {
            Text(key.title)
            Text(key.label).font(.caption).foregroundStyle(TileInk.secondary)
            Spacer()
            Text(radio.results[key] ?? "Unchecked")
              .foregroundStyle(radio.settings[key] == nil || ["Mismatch","Changed"].contains(radio.results[key] ?? "") ? gold : aqua)
            Button("Retry") { radio.retrySetting(key) }.controlSize(.small).disabled(radio.busy)
          }
        }
        Text("Confirmed means the cable returned your change. Retained means the value matched on the first check after reconnecting.").font(.caption).foregroundStyle(TileInk.secondary)
      }.card()
      }
          if !studio.demo {
            Button("Start demo") { radio.stop(); studio.startDemo(); studio.page = .monitor }
              .disabled(radio.selected != nil || radio.listening != nil)
            PassivePanel()
          } else { Button("Exit demo") { studio.stopDemo() } }
        }.padding(.top,10)

        }
      }.onAppear { if radio.listening != nil { showTools = true } }
        .onChange(of:radio.listening) { _,id in if id != nil { showTools = true } }
    }
  }
  private var devicePanel:some View {
    section("Device","cable.connector") {
      DisclosureGroup(isExpanded:$device) {
        VStack(alignment:.leading,spacing:10) {
        LabeledContent("Connection", value: radio.status)
        ForEach(0..<2,id: \.self) { index in
          LabeledContent("OUT" + String(index+1) + " USB ID", value: radio.usb[index] ?? "Unavailable")
            .monospacedDigit()
        }
        if let b = radio.selected?.beacon {
          LabeledContent("Product", value: "C2C615U · \(b.product)")
          LabeledContent(
            "MiBeacon",
            value: "v\(b.version) · \(b.auth) · " + (b.registered ? "Registered" : "Unregistered"))
        }
      ForEach(radio.services.keys.sorted(), id: \.self) { key in
        VStack(alignment: .leading, spacing: 9) {
          Text(key == "FE95" ? "FE95  ·  Xiaomi" : key).foregroundStyle(aqua)
          ForEach(radio.services[key] ?? [], id: \.self) {
            Text($0).font(.system(.callout, design: .monospaced))
          }
        }.card()
      }

        }.padding(.top,8)
      } label: { LabeledContent("Cable information",value:"C2C615U") }
      Divider()
      HStack {
        LabeledContent("Firmware",value:radio.firmware)
        Button { radio.readFirmware() } label: { Image(systemName:"arrow.clockwise") }.disabled(!radio.connected).help("Read firmware")
      }
      Divider()
      DisclosureGroup(isExpanded:$keyOpen) {
        if radio.hasKey {
          Button("Forget saved key",role:.destructive) { confirmForget = true }
            .disabled(radio.busy)
            .confirmationDialog("Forget this cable’s saved key?",isPresented:$confirmForget) {
              Button("Forget saved key",role:.destructive) { radio.forget() }
            } message: { Text("You’ll need the device token to authenticate again.") }
        }

        else { Text(radio.connected ? "No saved key for this cable." : "Connect a cable to manage its key.").foregroundStyle(TileInk.secondary) }
      } label: {
        LabeledContent("Saved key",value:radio.hasKey ? "In Keychain" : radio.connected ? "Not saved" : "—")
      }
    }
  }
  private var diagnosticsBody:some View {
    VStack(alignment:.leading,spacing:12) {
      HStack {
        Text(radio.status).font(.headline)
        Spacer()
        Button("Copy report") {
          NSPasteboard.general.clearContents()
          NSPasteboard.general.setString(radio.report, forType: .string)
        }
      }
      if !radio.packetStats.isEmpty {
        VStack(alignment: .leading, spacing: 8) {
          Text("Packet summary").font(.headline)
          ForEach(radio.packetStats.keys.sorted(), id: \.self) { name in
            LabeledContent(name, value: String(radio.packetStats[name] ?? 0))
          }
        }.card()
      }
      if radio.authorized {
        VStack(alignment: .leading, spacing: 10) {
      DisclosureGroup("Unidentified telemetry · local only",isExpanded:$telemetry) {
        VStack(alignment:.leading,spacing:8) {
          Text("Zero-based byte positions that changed during this connection. Known power, battery and USB fields are omitted from decoded packets. No extra reads are sent.")
            .foregroundStyle(TileInk.secondary).fixedSize(horizontal:false,vertical:true)
          if radio.telemetry.isEmpty { Text("Waiting for telemetry") }
          ForEach(radio.telemetry.keys.sorted(),id: \.self) { key in
            LabeledContent(key,value:radio.telemetry[key] ?? "").monospacedDigit()
          }
        }.padding(.top,8)
      }
          Text("Power fields  ·  local only").font(.headline)
          Text("Excluded from Copy report. Unknown formats stay unconverted.").foregroundStyle(TileInk.secondary)
          ForEach([5, 6, 12], id: \.self) { key in
            Text("2." + String(key) + "    " + (radio.readings[key] ?? "Unavailable")).font(
              .body.monospaced()
            ).textSelection(.enabled)
          }
        }.card()
      }
      VStack(alignment: .leading, spacing: 12) {
        HStack {
          Text("Connection log · 600 recent events").font(.headline)
          Spacer()
          Button("Clear") { radio.log = []; radio.packetStats = [:] }
        }
        Text(radio.log.isEmpty ? "No events" : radio.log.reversed().joined(separator: "\n")).font(
          .system(.callout, design: .monospaced)
        ).textSelection(.enabled)
      }.card()
    }
  }
}

struct AccessPanel: View {
  @EnvironmentObject var radio: Radio
  @State private var secret = ""
  @State private var importIssue = false
  private func importToken() {
    let panel = NSOpenPanel()
    panel.title = "Choose a text file containing only this cable’s token"
    panel.allowedContentTypes = [.plainText]
    panel.allowsMultipleSelection = false
    panel.canChooseDirectories = false
    guard panel.runModal() == .OK, let url = panel.url else { return }
    secret = ""
    importIssue = true
    guard let info = try? url.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey]),
          info.isRegularFile == true, let size = info.fileSize, (24...64).contains(size),
          let file = try? FileHandle(forReadingFrom: url) else { return }
    defer { try? file.close() }
    guard let data = try? file.read(upToCount: 65), let token = singleToken(data) else { return }
    secret = token
    importIssue = false
  }
  @State private var remember = false
  var body: some View {
    VStack(alignment:.leading,spacing:10) {
      if radio.loginFailed {
        Label("Authentication failed",systemImage:"exclamationmark.triangle.fill").font(.headline).foregroundStyle(.red)
      }
      Label(radio.access,systemImage:"lock.fill")
      if !radio.busy {
        Text(
          "Use the 12-byte Standard BLE device token for this cable. A Xiaomi account password or a 16-byte beacon key will not work. Keep this private."
        ).foregroundStyle(TileInk.secondary)
        HStack {
          SecureField("24 hexadecimal characters", text: $secret).textFieldStyle(.roundedBorder)
          Button("Open token file…") { importToken() }
          Button(radio.loginFailed ? "Retry with token" : "Authenticate") {
            radio.startLogin(secret, remember: remember)
            secret = ""
          }
          .disabled(hexToken(secret) == nil)
          if radio.hasKey {
            Button(radio.loginFailed ? "Retry saved key" : "Use saved key") {
              secret = ""
              radio.startLogin("", remember: true)
            }
          }
        }
        if importIssue && secret.isEmpty {
          Text("Choose a plain text file with just one 24-character hex token.").foregroundStyle(gold)
        }
        Text("Cuktech works locally. It cannot retrieve a token from your Xiaomi account.").font(.caption)
        Toggle("Save verified key in Keychain and reuse on reconnect", isOn: $remember)
      }
    }.card().onDisappear { secret = "" }
  }
}

struct PassivePanel: View {
  @EnvironmentObject var radio: Radio
  @EnvironmentObject var studio: Studio
  @State private var copied = false
  var body: some View {
    let trace = radio.capture
    let active = radio.listening != nil
    let _ = radio.updates
    VStack(alignment: .leading, spacing: 14) {
      HStack {
        Label("Passive capture", systemImage: "waveform.path.ecg").font(.title2.bold())
        Spacer()
        if active { Button("End capture") { radio.stop() } }
        if !trace.rows.isEmpty {
          Button(copied ? "Copied" : "Copy CSV") {
            NSPasteboard.general.clearContents()
            copied = NSPasteboard.general.setString(trace.csv, forType: .string)
            DispatchQueue.main.asyncAfter(deadline: .now() + 2) { copied = false }
          }
          Button("Save CSV") { studio.exportCapture(trace) }
        }
      }
      if !active {
        Text(
          radio.selected != nil
            ? "Disconnect first, then scan and choose Listen."
            : "Scan and choose Listen beside your cable. Starting a new capture replaces the previous one."
        ).foregroundStyle(TileInk.secondary)
      } else {
        Text(
          radio.connected
            ? "Mark each load again while connected. The cable may be silent until it receives a request."
            : "Keep the cable powered. Mark each load and wait about 15 seconds. Then choose Connect & listen above."
        ).foregroundStyle(TileInk.secondary)
        HStack {
          Text("Mark load").bold()
          ForEach(Capture.loads, id: \.self) { load in
            Button(load) { radio.mark(load) }.buttonStyle(.borderedProminent)
              .tint(trace.load == load ? aqua : Color.gray.opacity(0.4))
          }
          Spacer()
          Text("Marked  ·  " + trace.load).foregroundStyle(aqua)
        }
      }
      HStack(spacing: 24) {
        Label("\(trace.ads) advertisements", systemImage: "antenna.radiowaves.left.and.right")
        Label("\(trace.notifications) notifications", systemImage: "waveform")
        Text("\(trace.rows.count) rows").foregroundStyle(TileInk.secondary)
      }.monospacedDigit()
      if radio.connected && active {
        HStack {
          ForEach(radio.subscribed.keys.sorted(), id: \.self) { id in
            Text(id + "  " + (radio.subscribed[id] ?? "—")).font(.caption.monospaced())
              .foregroundStyle(radio.subscribed[id] == "On" ? aqua : gold)
          }
        }
      }
      if trace.dropped > 0 {
        Text("Buffer rolled over. \(trace.dropped) earlier rows omitted.").foregroundStyle(gold)
      }
      Text(
        "No login or charging commands. Connecting enables Bluetooth notifications and reads accessible data. CSV includes device payloads. Review it before sharing."
      ).font(.callout).foregroundStyle(TileInk.secondary)
    }.card()
    if !trace.latest.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        Text("Latest payloads").font(.headline)
        Text(
          "Byte positions start at zero. Changes exclude the MiBeacon counter and masked address. A change alone cannot establish wattage."
        ).foregroundStyle(TileInk.secondary)
        ForEach(trace.latest.keys.sorted(), id: \.self) { key in
          if let row = trace.latest[key] {
            Divider()
            HStack {
              Text(key).bold().foregroundStyle(aqua)
              Spacer()
              Text(
                "\(trace.packets[key,default:0]) samples  ·  \(trace.changes[key,default:0]) changes"
              )
            }
            Text(row.hex).font(.body.monospaced()).textSelection(.enabled)
            Text(row.change).font(.callout).foregroundStyle(TileInk.secondary)
          }
        }
      }.card()
    }
    if !trace.rows.isEmpty {
      VStack(alignment: .leading, spacing: 8) {
        Text("Recent activity").font(.headline)
        ForEach(Array(trace.rows.suffix(12).reversed())) { row in
          HStack {
            Text(row.date.formatted(date: .omitted, time: .standard)).foregroundStyle(TileInk.secondary)
            Text(row.load).foregroundStyle(gold)
            Text(row.source)
            Text(row.source == "Event" ? row.hex : row.change).lineLimit(1).foregroundStyle(
              .secondary)
          }.font(.callout.monospaced())
        }
      }.card()
    }
  }
}

struct LiveControls: View {
  @EnvironmentObject var radio: Radio
  @State private var level = 50.0
  @ViewBuilder func toggle(_ title: String, _ key: Property) -> some View {
    if let value = radio.shown(key) {
      Toggle(title + (radio.settings[key] == nil ? " · cached" : ""), isOn: Binding(get: { value == 1 }, set: { radio.apply(key, $0 ? 1 : 0) }))
        .disabled(radio.settings[key] == nil)
    } else { LabeledContent(title, value: "—").foregroundStyle(TileInk.secondary) }
  }
  @AppStorage("cableSettingsExpanded") private var expanded = true
  @ViewBuilder private func cell(_ title:String,_ key:Property) -> some View {
    if let value = radio.shown(key) {
      VStack(spacing:1) {
        Toggle(title,isOn:Binding(get:{ value == 1 },set:{ radio.apply(key,$0 ? 1 : 0) }))
          .labelsHidden().accessibilityLabel(title).help(title)
          .disabled(radio.settings[key] == nil)
        if radio.settings[key] == nil { Text("Cached").font(.caption2).foregroundStyle(TileInk.secondary) }
      }
    } else { Text("—").foregroundStyle(TileInk.secondary) }
  }
  private var charging: some View {
    Grid(horizontalSpacing:16,verticalSpacing:9) {
      GridRow {
        Text("Charging controls").font(.headline).frame(maxWidth:.infinity,alignment:.leading)
        ForEach(["Safe charging","UFCS","SCP"],id:\.self) { label in
          Text(label).foregroundStyle(TileInk.secondary).frame(maxWidth:.infinity)
        }
      }
      GridRow {
        Text("OUT1").bold().foregroundStyle(aqua).gridColumnAlignment(.leading)
        cell("OUT1 safe charging",.safe1)
        cell("OUT1 UFCS",.ufcs1)
        Text("—").foregroundStyle(TileInk.secondary).help("SCP is available on OUT2 only")
      }
      GridRow {
        Text("OUT2").bold().foregroundStyle(gold)
        cell("OUT2 safe charging",.safe2)
        cell("OUT2 UFCS",.ufcs2)
        cell("OUT2 SCP",.scp2)
      }
    }.controlSize(.small)
  }
  var body: some View {
    DisclosureGroup(isExpanded:$expanded) {
      VStack(alignment:.leading,spacing:14) {
        Divider()
        charging
        Divider()
        toggle("Screen display", .display)
        if let current = radio.shown(.brightness) {
          HStack {
            Text(radio.settings[.brightness] == nil ? "Brightness · cached" : "Brightness")
            Slider(value: $level, in: 10...100, step: 1)
            Text("\(Int(level))%").monospacedDigit()
            Button("Apply") { radio.setBrightness(Int(level)) }.disabled(current == Int(level) || radio.settings[.brightness] == nil)
          }.disabled(radio.settings[.brightness] == nil).onAppear { level = Double(max(10,current)) }
            .onChange(of: current) { _, n in level = Double(max(10,n)) }
        } else { LabeledContent("Brightness", value: "—") }
        if radio.shown(.lock) != nil { toggle("Lock screen interface", .lock) }
        if radio.shown(.lock) == 1, let page = radio.shown(.page) {
          Picker(radio.settings[.page] == nil ? "Screen · cached" : "Screen", selection: Binding(get: {page}, set: {radio.apply(.page,$0)})) {
            Text("Main").tag(0)
            Text("OUT1 + OUT2").tag(1)
          }.pickerStyle(.segmented).disabled(radio.settings[.page] == nil || radio.settings[.lock] != 1)
        } else if let interval = radio.shown(.interval) {
          Picker(radio.settings[.interval] == nil ? "Rotation · cached" : "Rotation", selection: Binding(get: {interval}, set: {radio.apply(.interval,$0)})) {
            if interval == 0 { Text("Off").tag(0) }
            ForEach([2,5,8,10], id: \.self) { Text("\($0)s").tag($0) }
          }.pickerStyle(.segmented).disabled(radio.settings[.lock] == 1 || radio.settings[.interval] == nil)
        }
        Text("Changing charging protocols may briefly interrupt power. Unavailable settings show a dash.").font(.callout).foregroundStyle(TileInk.secondary)
      }.padding(.top,8).disabled(radio.busy)
    } label: {
      HStack {
        Label("Cable settings",systemImage:"slider.horizontal.3").font(.headline)
        if radio.busy { ProgressView().controlSize(.small) }
        Text(radio.settingNote).lineLimit(1).foregroundStyle(TileInk.secondary)
        Spacer()
        if expanded { Button("Refresh settings") { radio.loadSettings() }.disabled(radio.busy) }
      }
    }.card()
  }
}

struct EnergySummary: View {
  @EnvironmentObject var radio: Radio
  let session: Session
  private func name(_ raw: String) -> String {
    if raw == "Unknown" { return "Unidentified or changing device" }
    let d = Accessory(raw:raw)
    return radio.names[d.code] ?? d.name
  }
  private func item(_ label: String, _ value: String, _ ink:Color = .primary) -> some View {
    VStack(alignment:.leading,spacing:5) {
      Text(label).font(.callout).foregroundStyle(TileInk.secondary)
      Text(value).font(.headline).monospacedDigit().foregroundStyle(ink)
    }.frame(maxWidth:.infinity,alignment:.leading)
  }
  var body: some View {
    VStack(alignment:.leading,spacing:12) {
      let names = session.devices(radio.names)
      HStack {
        Text("Session energy · " + names.joined(separator:" + ")).font(.title3.bold())
        Spacer()
        if names.count > 1 || (session.oneWh > 0 && session.twoWh > 0) {
          Text("Combined").font(.caption.bold()).foregroundStyle(aqua).padding(.horizontal,9).padding(.vertical,4).background(aqua.opacity(0.13),in:Capsule())
        }
      }
      HStack {
        item("Session input",number(session.paired > 0 ? session.inputWh : nil,3) + " Wh", Ink.input)
        item("Conversion loss",number(session.loss,3) + " Wh", Ink.loss)
        item("Session efficiency",number(session.efficiency) + "%", Ink.efficiency)
        item("Coverage",number(session.coverage) + "%")
        item("Estimated output",number(session.estimatedWh,3) + " Wh", Ink.output)
      }
      DisclosureGroup("Device energy and sampling") {
        VStack(alignment:.leading,spacing:8) {
          ForEach(session.byDevice.keys.sorted(),id: \.self) { key in
            LabeledContent(name(key),value:number(session.byDevice[key],3) + " Wh").monospacedDigit()
          }
          Text("Devices with matching USB product IDs share a total across both ports.")
          Divider()
          SamplingSummary(session:session)
        }.padding(.top,8)
      }
    }
  }
}

struct SamplingSummary: View {
  let session: Session
  private var coverageLine: String {
    let percent = number(session.coverage)
    let time = number(session.duration)
    let matched = number(session.paired)
    return "Regular coverage \(percent)% of \(time) s  ·  Paired input and output \(matched) s"
  }
  private var gapLine: String {
    let skipped = number(session.skipped)
    let count = session.gaps - session.shortGaps
    return "\(session.shortGaps) estimated intervals  ·  \(count) excluded intervals  ·  \(skipped) s excluded"
  }
  var body: some View {
    VStack(alignment:.leading,spacing:7) {
      Text(session.stats).font(.headline)
      Text(coverageLine)
      Text(gapLine)
      Text("Coverage counts intervals up to 2 s between the first and latest samples. Totals include estimates for intervals over 2 s through 5 s. Longer gaps are excluded. Input, loss and efficiency use paired readings only.")
        .foregroundStyle(TileInk.secondary).fixedSize(horizontal:false,vertical:true)
      if let loss = session.loss, loss < 0 {
        Text("Output exceeds measured input. Check calibration and sampling alignment.").foregroundStyle(gold)
      }
    }.font(.callout).monospacedDigit()
  }
}


struct MeasurementTools: View {
  @EnvironmentObject var radio: Radio
  @State private var draft = [1.0,1.0]
  @AppStorage("prefs.sampling") private var sampling = false
  @AppStorage("prefs.calibration") private var calibration = false
  var body:some View {
    DisclosureGroup("Sampling statistics",isExpanded:$sampling) {
      SamplingSummary(session:radio.live).padding(.top,8)
    }
    Divider()
    DisclosureGroup("Output calibration" + (radio.factors == [1,1] ? "" : " · Active"),isExpanded:$calibration) {
      if radio.authorized {
        VStack(alignment:.leading,spacing:10) {
          Text("At a steady load, divide reference watts by uncorrected cable watts. Reset to 1.000 before comparing. Changes affect future power and energy samples for this cable. Voltage and current stay raw.")
            .foregroundStyle(TileInk.secondary).fixedSize(horizontal:false,vertical:true)
          ForEach(0..<2,id: \.self) { i in
            HStack {
              Text("OUT" + String(i+1)).foregroundStyle(i == 0 ? aqua : gold)
              Slider(value:$draft[i],in:0.8...1.2,step:0.001)
              Text("× " + number(draft[i],3)).monospacedDigit()
              Stepper("Adjust",value:$draft[i],in:0.8...1.2,step:0.001).labelsHidden()
            }
          }
          HStack {
            Button("Reset") { draft = [1,1]; radio.calibrate(draft) }
            Spacer()
            Button("Apply calibration") { radio.calibrate(draft) }.disabled(draft == radio.factors)
          }
        }.padding(.top,8)

      } else { Text("Connect and authorize your cable to calibrate it.").foregroundStyle(TileInk.secondary) }
    }.onAppear { draft = radio.factors }.onChange(of:radio.factors) { _, f in draft = f }
  }
}
