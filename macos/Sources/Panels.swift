import SwiftUI
import UserNotifications

struct ControlsPanel: View {
  @EnvironmentObject var studio: Studio
  @State private var reset = false
  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      if !studio.demo {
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
            Text("Data transfer up to 480 Mbps").foregroundStyle(.secondary)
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
        ).foregroundStyle(.secondary)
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
          .foregroundStyle(.secondary)
      }
    }.toggleStyle(.switch)
      .confirmationDialog("Reset simulated controls?", isPresented: $reset) {
        Button("Reset demo", role: .destructive) { studio.controls = Controls() }
      }
  }
}
struct SessionsPanel: View {
  @EnvironmentObject var studio: Studio
  @State private var deleting: UUID?
  var body: some View {
    if studio.history.isEmpty {
      ContentUnavailableView(
        "No saved sessions", systemImage: "chart.xyaxis.line",
        description: Text(
          "In Demo, choose Save session on the Monitor tab. Saved samples stay on this Mac."))
    } else {
      LazyVStack(spacing: 16) {
        ForEach(studio.history) { entry in
          VStack {
            HStack {
              Text("DEMO").foregroundStyle(gold).bold()
              Text(entry.samples.first?.time.formatted() ?? "—")
              Text("\(entry.samples.count) samples · \(number(entry.wattHours,3)) Wh")
                .foregroundStyle(.secondary)
              Spacer()
              Button("CSV") { studio.export(entry) }
              Button("Delete", role: .destructive) { deleting = entry.id }
            }.padding(.horizontal, 6)
            if let end = entry.samples.last?.time {
              DisclosureGroup(
                "Power curve ending at " + end.formatted(date: .omitted, time: .standard)
              ) { Curve(samples: entry.samples) }
            }
          }.card()
        }
      }.confirmationDialog(
        "Delete this saved session?",
        isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } })
      ) {
        Button("Delete", role: .destructive) {
          studio.persist(studio.history.filter { $0.id != deleting })
        }
      }
    }
  }
}
struct Diagnostics: View {
  @EnvironmentObject var radio: Radio
  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      HStack {
        Text("Bluetooth").font(.headline)
        Spacer()
        Button("Read firmware") { radio.readFirmware() }.disabled(!radio.connected)
        Button("Copy report") {
          NSPasteboard.general.clearContents()
          NSPasteboard.general.setString(radio.report, forType: .string)
        }
      }
      VStack(alignment: .leading, spacing: 12) {
        LabeledContent("Connection", value: radio.status)
        LabeledContent("Firmware", value: radio.firmware)
        if let b = radio.selected?.beacon {
          LabeledContent("Product", value: "C2C615U · \(b.product)")
          LabeledContent(
            "MiBeacon",
            value: "v\(b.version) · \(b.auth) · " + (b.registered ? "Registered" : "Unregistered"))
        }
        Divider()
        Toggle("Automatically reconnect", isOn: $radio.retry)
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
      }.card()
      ForEach(radio.services.keys.sorted(), id: \.self) { key in
        VStack(alignment: .leading, spacing: 9) {
          Text(key == "FE95" ? "FE95  ·  Xiaomi" : key).foregroundStyle(aqua)
          ForEach(radio.services[key] ?? [], id: \.self) {
            Text($0).font(.system(.callout, design: .monospaced))
          }
        }.card()
      }
      VStack(alignment: .leading, spacing: 12) {
        HStack {
          Text("Connection log").font(.headline)
          Spacer()
          Button("Clear") { radio.log = [] }
        }
        Text(radio.log.isEmpty ? "No events" : radio.log.reversed().joined(separator: "\n")).font(
          .system(.callout, design: .monospaced)
        ).textSelection(.enabled)
      }.card()
    }
  }
}
