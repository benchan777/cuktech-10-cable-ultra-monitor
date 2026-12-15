import Charts
import SwiftUI

let aqua = Color(red: 0.23, green: 0.84, blue: 0.87)
let gold = Color(red: 1, green: 0.76, blue: 0.29)
extension View {
  func card() -> some View {
    padding(20).frame(maxWidth: .infinity, alignment: .leading)
      .background(Color.white.opacity(0.048), in: RoundedRectangle(cornerRadius: 20))
      .overlay(RoundedRectangle(cornerRadius: 20).strokeBorder(.white.opacity(0.08)))
  }
}
func number(_ x: Double?, _ places: Int = 1) -> String {
  guard let x else { return "—" }
  return x.formatted(.number.precision(.fractionLength(places)))
}
struct PortView: View {
  @EnvironmentObject var studio: Studio
  let title: String
  let color: Color
  let reading: Port?
  let energy: Double
  private var first: Bool { title == "OUT1" }
  @ViewBuilder private func control(_ label: String, _ key: Property) -> some View {
    if let n = radio.shown(key) {
      VStack(spacing: 2) {
        Toggle(label, isOn: Binding(get: { n == 1 }, set: { radio.apply(key, $0 ? 1 : 0) }))
          .toggleStyle(.switch).fixedSize()
          .disabled(radio.busy || radio.settings[key] == nil)
        if radio.settings[key] == nil { Text("Cached").font(.caption2).foregroundStyle(.secondary) }
      }
    } else { Text(label + "  —").foregroundStyle(.secondary) }
  }
  @EnvironmentObject var radio: Radio
  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      HStack {
        Image(systemName: "cable.connector").font(.title2)
        Text(title).font(.headline)
        Spacer()
        Text("Session").font(.caption).foregroundStyle(.secondary)
        Text(number(energy,3) + " Wh").font(.headline).monospacedDigit()
      }.foregroundStyle(color)
      HStack(alignment: .firstTextBaseline, spacing: 6) {
        Text(number(reading?.watts)).font(.system(size: 44, weight: .medium, design: .rounded))
          .contentTransition(.numericText())
        Text("W").font(.title).foregroundStyle(color)
        Spacer()
        Text(number(reading?.volts) + " V   " + number(reading?.amps, 2) + " A")
          .font(.title3).foregroundStyle(.secondary)
      }.monospacedDigit()
      if !studio.demo && radio.authorized {
        let index = title == "OUT1" ? 0 : 1
        DeviceRow(index: index, color: color, powered: (reading?.volts ?? 0) > 0.5)
      }
      GeometryReader { area in
        Capsule().fill(.white.opacity(0.09)).overlay(alignment: .leading) {
          Capsule().fill(color.gradient).frame(
            width: area.size.width * CGFloat(min(1, (reading?.watts ?? 0) / 140)))
        }
      }.frame(height: 5)
      if !studio.demo && radio.authorized {
        HStack(spacing: 8) {
          control("Safe charging", first ? .safe1 : .safe2)
          Spacer(minLength: 2)
          control("UFCS", first ? .ufcs1 : .ufcs2)
          if !first {
            Spacer(minLength: 2)
            control("SCP", .scp2)
          }
        }.controlSize(.small).font(.callout).frame(minHeight: 30)
      }
    }.card()
      .background(
        LinearGradient(
          colors: [color.opacity(0.1), .clear], startPoint: .topLeading, endPoint: .bottomTrailing),
        in: RoundedRectangle(cornerRadius: 20))
  }
}
struct Curve: View {
  let samples: [Sample]
  var export: (() -> Void)? = nil
  @State private var seconds = 60
  var body: some View {
    let end = samples.last?.time ?? Date()
    let start = end.addingTimeInterval(-Double(seconds))
    let visible = samples.filter { $0.time >= start }
    VStack(spacing: 18) {
      HStack {
        Text("Power over time").font(.headline)
        Label("OUT1", systemImage: "circle.fill").foregroundStyle(aqua).font(.caption)
        Label("OUT2", systemImage: "circle.fill").foregroundStyle(gold).font(.caption)
        Spacer()
        if let export { Button("Export CSV", action: export).disabled(samples.isEmpty) }
        Picker("Range", selection: $seconds) {
          Text("1 min").tag(60)
          Text("5 min").tag(300)
          Text("15 min").tag(900)
        }.labelsHidden().pickerStyle(.segmented).frame(width: 190)
      }
      Chart(visible) { s in
        LineMark(
          x: .value("Time", s.time), y: .value("Watts", s.one.watts), series: .value("Port", "OUT1")
        )
        .foregroundStyle(aqua)
        LineMark(
          x: .value("Time", s.time), y: .value("Watts", s.two.watts), series: .value("Port", "OUT2")
        )
        .foregroundStyle(gold)
      }.chartYScale(domain: 0.0...140.0).chartXScale(domain: start...end)
        .chartYAxis {
          AxisMarks(position: .leading, values: [0.0, 35.0, 70.0, 105.0, 140.0]) {
            AxisGridLine(stroke: StrokeStyle(dash: [4, 4]))
            AxisValueLabel()
          }
        }
        .chartXAxis {
          AxisMarks(values: .automatic(desiredCount: 5)) {
            AxisValueLabel(format: .dateTime.minute().second())
          }
        }
        .frame(height: 190)
        .overlay {
          if samples.isEmpty {
            Text("No power samples").foregroundStyle(.secondary).padding(8).background(
              .regularMaterial, in: Capsule())
          }
        }
    }.card()
  }
}
struct Monitor: View {
  @EnvironmentObject var studio: Studio
  @EnvironmentObject var radio: Radio
  var body: some View {
    let session = studio.demo ? studio.session : radio.live
    let last = studio.demo ? session.samples.last : radio.output
    VStack(spacing: 16) {
      HStack(alignment: .top, spacing: 18) {
        VStack(alignment: .leading, spacing: 4) {
          metric("Combined output", number(last?.total) + " W")
          Text(number(session.wattHours,3) + " Wh · session").font(.callout).monospacedDigit().foregroundStyle(.secondary)
        }
        if !studio.demo {
          VStack(alignment: .leading, spacing: 4) {
            metric("Input", number(radio.input?.watts) + " W")
            Text(number(radio.input?.volts, 2) + " V · " + number(radio.input?.amps, 2) + " A")
              .font(.callout).monospacedDigit().foregroundStyle(.secondary)
          }
        }
        if !studio.demo {
          metric("Efficiency · 5s", number(radio.powerRatio?.efficiency) + "%")
          metric("Power loss · 5s", number(radio.powerRatio?.loss, 2) + " W")
        }
        Spacer()
        if studio.demo {
          Button("Save session") {
            studio.saveSession()
            studio.page = .history
          }.disabled(last == nil)
          Button("Export CSV") { studio.export(studio.session) }.disabled(last == nil)
        } else {
          metric("Firmware", radio.firmware)
          metric("Signal", radio.signal.map { "\($0) dBm" } ?? "—")
        }
      }.card()
      HStack(spacing: 16) {
        PortView(title: "OUT1", color: aqua, reading: last?.one, energy: session.oneWh)
        PortView(title: "OUT2", color: gold, reading: last?.two, energy: session.twoWh)
      }
      if studio.demo || radio.authorized {
        ControlsPanel()
        if !studio.demo { EnergySummary(session:session).card() }
      }
      if radio.authorized && !studio.demo {
        Curve(samples: session.samples, export: { studio.export(session, live: true) })
      } else { Curve(samples: session.samples) }
      Label(
        "Efficiency and loss use a rolling 5-second average of paired readings. Energy skips gaps over 5 seconds.", systemImage: "info.circle"
      )
      .font(.callout).foregroundStyle(.secondary).frame(maxWidth: .infinity, alignment: .leading)
    }
  }
  func metric(_ label: String, _ value: String) -> some View {
    VStack(alignment: .leading, spacing: 5) {
      Text(label).foregroundStyle(.secondary)
      Text(value).font(.system(size: 21, weight: .medium, design: .rounded)).monospacedDigit()
    }
  }
}

extension Accessory: Identifiable {
  var id: String { code }
}

struct DeviceRow: View {
  @EnvironmentObject var radio: Radio
  let index: Int
  let color: Color
  let powered: Bool
  @State private var editing: Accessory?
  @State private var draft = ""
  var body: some View {
    HStack(spacing: 8) {
      if let raw = radio.usb[index] {
        let device = Accessory(raw: raw)
        Button {
          draft = radio.names[device.code] ?? device.name
          editing = device
        } label: {
          HStack(spacing: 6) {
            Image(systemName: device.symbol).foregroundStyle(color)
            Text(radio.names[device.code] ?? device.name).lineLimit(1)
            Image(systemName: "pencil").foregroundStyle(.secondary)
          }
        }.buttonStyle(.plain).help("Rename device")
      } else {
        Text((radio.sockets[index].attached ?? powered) ? "Connected device" : "No device")
          .foregroundStyle(.secondary)
      }
      Spacer(minLength: 4)
      if let level = radio.battery[index] {
        HStack(spacing: 6) {
          HStack(spacing: 1) {
            RoundedRectangle(cornerRadius: 3).strokeBorder(.secondary, lineWidth: 1)
              .frame(width: 29, height: 14)
              .overlay(alignment: .leading) {
                RoundedRectangle(cornerRadius: 1.5)
                  .fill(level <= 20 ? Color.red : Color.green)
                  .frame(width: 25 * CGFloat(level) / 100, height: 10).padding(.leading, 2)
              }
            Capsule().fill(.secondary).frame(width: 2, height: 6)
          }.accessibilityHidden(true)
          Text("\(level)%").monospacedDigit()
        }.fixedSize().accessibilityElement(children: .ignore).accessibilityLabel("Battery \(level) percent")
      }
    }.font(.callout).frame(height: 20)
    .popover(item: $editing) { device in
      VStack(alignment: .leading, spacing: 12) {
        Text("Device name").font(.headline)
        TextField(device.name, text: $draft)
        Text("This name applies on both outputs to all devices with the same USB vendor and product IDs.")
          .font(.caption).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
        HStack {
          Button("Reset") { radio.rename(device, to: ""); editing = nil }
          Spacer()
          Button("Cancel") { editing = nil }
          Button("Save") { radio.rename(device, to: draft); editing = nil }
            .keyboardShortcut(.defaultAction)
            .disabled(draft.count > 36 || draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
      }.frame(width: 290).padding(18)
    }
  }
}
