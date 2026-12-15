import AppKit
import SwiftUI

@main
struct CuktechApp: App {
  @StateObject private var radio = Radio()
  @StateObject private var studio = Studio()
  var body: some Scene {
    Window("Cuktech", id: "main") {
      Dashboard().environmentObject(radio).environmentObject(studio)
        .onAppear {
          radio.saveHistory = { [weak studio] value in studio?.saveLive(value) }
          radio.launch()
        }
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.willTerminateNotification)) { _ in radio.checkpoint() }
        .onReceive(NotificationCenter.default.publisher(for: .showMonitor)) { _ in
          studio.page = .monitor
        }
        .preferredColorScheme(.dark).tint(aqua)
    }.defaultSize(width: 1010, height: 820).windowStyle(.hiddenTitleBar)
    MenuBarExtra {
      QuickPanel().environmentObject(radio).environmentObject(studio)
    } label: {
      if studio.demo {
        Text("Demo " + number(studio.session.samples.last?.total) + " W")
      } else {
        if let sample = radio.output {
          Text(number(sample.total) + " W")
        } else {
          Image(systemName: radio.connected ? "bolt.circle.fill" : "bolt.circle")
        }
      }
    }.menuBarExtraStyle(.window)
  }
}
struct QuickPanel: View {
  @EnvironmentObject var radio: Radio
  @EnvironmentObject var studio: Studio
  @Environment(\.openWindow) var openWindow
  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      Label("Cuktech  ·  C2C615U", systemImage: "bolt.fill").font(.headline)
      if studio.demo {
        Text("Simulated power").foregroundStyle(.orange)
        LabeledContent("OUT1", value: number(studio.session.samples.last?.one.watts) + " W")
        LabeledContent("OUT2", value: number(studio.session.samples.last?.two.watts) + " W")
      } else {
        Text(radio.status)
        if let input = radio.input {
          LabeledContent("Input", value: number(input.watts) + " W")
        }
        if let s = radio.output {
          LabeledContent("Combined", value: number(s.total) + " W")
          LabeledContent("OUT1", value: number(s.one.watts) + " W")
          LabeledContent("OUT2", value: number(s.two.watts) + " W")
        }
        LabeledContent("Firmware", value: radio.firmware)
      }
      Divider()
      HStack {
        Button("Open Cuktech") {
          openWindow(id: "main")
          NSApp.activate(ignoringOtherApps: true)
        }
        Spacer()
        Button("Quit") { radio.checkpoint(); NSApp.terminate(nil) }
      }
    }.padding().frame(width: 280)
  }
}
struct Dashboard: View {
  @EnvironmentObject var radio: Radio
  @EnvironmentObject var studio: Studio
  var body: some View {
    VStack(spacing: 0) {
      HStack(spacing: 13) {
        Image(systemName: "bolt.fill").foregroundStyle(.black).font(.title2).frame(
          width: 40, height: 40
        ).background(aqua.gradient, in: RoundedRectangle(cornerRadius: 13))
        VStack(alignment: .leading, spacing: 2) {
          Text("Cuktech").font(.title2.bold())
          Text("CUKTECH 10 Cable Ultra   /   C2C615U   ·   v0.5").foregroundStyle(.secondary)
        }
        Spacer()
        Circle().fill(studio.demo ? gold : (radio.connected ? aqua : Color.gray)).frame(
          width: 8, height: 8)
        Text(studio.demo ? "Demo" : radio.status).lineLimit(2)
        if !studio.demo {
          if radio.selected != nil || radio.scanning {
            Button(radio.listening != nil ? "Stop" : (radio.connected ? "Disconnect" : "Stop")) {
              radio.stop()
            }
          } else {
            Button("Scan") { radio.scan() }.buttonStyle(.borderedProminent)
          }
        }
        Button(studio.demo ? "Exit demo" : "Demo") {
          if studio.demo {
            studio.stopDemo()
          } else {
            radio.stop()
            studio.startDemo()
            studio.page = .monitor
          }
        }.disabled(!studio.demo && radio.selected != nil)
          .help("Disconnect before entering demo. Live sessions save automatically.")
      }.padding(.bottom, 18)
      Picker("Section", selection: $studio.page) {
        ForEach(Page.allCases, id: \.self) { page in
          Label(page.rawValue, systemImage: page.symbol).tag(page)
        }
      }.pickerStyle(.segmented).labelsHidden()
      ScrollView {
        VStack(alignment: .leading, spacing: 18) {
          if radio.scanning {
            if radio.devices.isEmpty {
              Text("Power the cable and disconnect other Bluetooth clients.").foregroundStyle(
                .secondary)
            }
            ForEach(radio.devices) { device in
              HStack {
                Label(
                  "C2C615U · " + String(device.id.uuidString.prefix(6)),
                  systemImage: "cable.connector")
                Text(device.beacon == nil ? "Name only" : "Product 30415")
                Spacer()
                Text("\(device.signal) dBm")
                if radio.listening == nil {
                  Button("Listen") {
                    radio.listen(device)
                    studio.page = .passive
                  }.disabled(device.beacon?.matches != true).buttonStyle(.borderedProminent)
                  Button("Connect") {
                    radio.connect(device)
                    studio.page = .monitor
                  }
                } else if radio.listening == device.id {
                  Button("Connect & listen") {
                    radio.connect(device)
                    studio.page = .passive
                  }.buttonStyle(.borderedProminent)
                }
              }.card()
            }
          }
          if studio.demo {
            Label(
              "Demo • Simulated values only. Save samples before exiting.", systemImage: "flask"
            ).foregroundStyle(gold)
          } else if radio.listening != nil && studio.page != .passive {
            Button("View passive capture") { studio.page = .passive }
          } else if studio.page == .monitor {
            if radio.connected {
              AccessPanel().id(radio.selected?.id)
            } else {
              Label(
                radio.connected
                  ? "Bluetooth is connected. Live power and settings require Xiaomi authentication."
                  : "Choose Scan → Connect → Authorize for live power. Listen opens passive diagnostics.",
                systemImage: radio.connected ? "lock" : "info.circle"
              ).foregroundStyle(.secondary)
            }
          }
          switch studio.page {
          case .monitor: Monitor()
          case .passive:
            if studio.demo { Text("Exit Demo to use passive capture.") } else { PassivePanel() }
          case .controls: ControlsPanel()
          case .history: SessionsPanel().onAppear { radio.checkpoint() }
          case .details: Diagnostics()
          }
        }.padding(.vertical, 20).padding(.horizontal, 1)
      }.scrollIndicators(.hidden)
    }.padding(.horizontal, 26).padding(.top, 28)
      .frame(minWidth: 860, minHeight: 610)
      .background(
        LinearGradient(
          colors: [
            Color(red: 0.065, green: 0.102, blue: 0.13),
            Color(red: 0.035, green: 0.047, blue: 0.064),
          ], startPoint: .topLeading, endPoint: .bottomTrailing
        ).ignoresSafeArea()
      )
      .alert(
        "Cuktech",
        isPresented: Binding(get: { studio.issue != nil }, set: { if !$0 { studio.issue = nil } })
      ) {
        Button("OK") { studio.issue = nil }
      } message: {
        Text(studio.issue ?? "")
      }
  }
}
