import AppKit
import SwiftUI

@main
struct CurrentApp: App {
  @StateObject private var radio = Radio()
  @StateObject private var studio = Studio()
  var body: some Scene {
    Window("Current", id: "main") {
      Dashboard().environmentObject(radio).environmentObject(studio)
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
        Image(systemName: radio.connected ? "bolt.circle.fill" : "bolt.circle")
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
      Label("Current  ·  C2C615U", systemImage: "bolt.fill").font(.headline)
      if studio.demo {
        Text("Simulated power").foregroundStyle(.orange)
        LabeledContent("OUT1", value: number(studio.session.samples.last?.one.watts) + " W")
        LabeledContent("OUT2", value: number(studio.session.samples.last?.two.watts) + " W")
      } else {
        Text(radio.status)
        LabeledContent("Firmware", value: radio.firmware)
      }
      Divider()
      HStack {
        Button("Open Current") {
          openWindow(id: "main")
          NSApp.activate(ignoringOtherApps: true)
        }
        Spacer()
        Button("Quit") { NSApp.terminate(nil) }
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
          Text("Current").font(.title2.bold())
          Text("CUKTECH 10 Cable Ultra   /   C2C615U").foregroundStyle(.secondary)
        }
        Spacer()
        Circle().fill(studio.demo ? gold : (radio.connected ? aqua : Color.gray)).frame(
          width: 8, height: 8)
        Text(studio.demo ? "Demo" : radio.status).lineLimit(2)
        if !studio.demo {
          if radio.selected != nil || radio.scanning {
            Button(radio.connected ? "Disconnect" : "Stop") { radio.stop() }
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
          .help("Disconnect before entering demo. Save a session before exiting to keep samples.")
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
                Button("Connect") { radio.connect(device) }
              }.card()
            }
          }
          if studio.demo {
            Label(
              "Demo • Simulated values only. Save samples before exiting.", systemImage: "flask"
            ).foregroundStyle(gold)
          } else if studio.page == .monitor {
            Label(
              radio.connected
                ? "Bluetooth is connected. Live power and settings require Xiaomi authentication."
                : "Scan to read cable information or choose Demo to preview charging data.",
              systemImage: radio.connected ? "lock" : "info.circle"
            ).foregroundStyle(.secondary)
          }
          switch studio.page {
          case .monitor: Monitor()
          case .controls: ControlsPanel()
          case .history: SessionsPanel()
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
        "Current",
        isPresented: Binding(get: { studio.issue != nil }, set: { if !$0 { studio.issue = nil } })
      ) {
        Button("OK") { studio.issue = nil }
      } message: {
        Text(studio.issue ?? "")
      }
  }
}
