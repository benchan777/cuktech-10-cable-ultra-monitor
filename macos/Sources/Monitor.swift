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
  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      HStack {
        Image(systemName: "cable.connector").font(.title2)
        Text(title).font(.headline)
        Spacer()
        Text(reading == nil ? "Awaiting data" : (studio.demo ? "Simulated" : "Measured"))
          .foregroundStyle(.secondary).font(
            .caption)
      }.foregroundStyle(color)
      HStack(alignment: .firstTextBaseline, spacing: 6) {
        Text(number(reading?.watts)).font(.system(size: 44, weight: .medium, design: .rounded))
          .contentTransition(.numericText())
        Text("W").font(.title).foregroundStyle(color)
        Spacer()
        Text(number(reading?.volts) + " V   " + number(reading?.amps, 2) + " A")
          .font(.title3).foregroundStyle(.secondary)
      }.monospacedDigit()
      GeometryReader { area in
        Capsule().fill(.white.opacity(0.09)).overlay(alignment: .leading) {
          Capsule().fill(color.gradient).frame(
            width: area.size.width * CGFloat(min(1, (reading?.watts ?? 0) / 140)))
        }
      }.frame(height: 5)
    }.card()
      .background(
        LinearGradient(
          colors: [color.opacity(0.1), .clear], startPoint: .topLeading, endPoint: .bottomTrailing),
        in: RoundedRectangle(cornerRadius: 20))
  }
}
struct Curve: View {
  let samples: [Sample]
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
      HStack(spacing: 20) {
        metric("Combined output", number(last?.total) + " W")
        if !studio.demo {
          metric("Efficiency", number(radio.powerRatio?.efficiency) + "%")
          metric("Power loss", number(radio.powerRatio?.loss, 2) + " W")
        }
        Spacer()
        if studio.demo {
          Button("Save session") {
            studio.saveSession()
            studio.page = .history
          }.disabled(last == nil)
          Button("Export CSV") { studio.export(studio.session) }.disabled(last == nil)
        } else {
          metric("Input", number(radio.input?.watts) + " W")
          metric("Firmware", radio.firmware)
          metric("Signal", radio.signal.map { "\($0) dBm" } ?? "—")
        }
      }.card()
      HStack(spacing: 16) {
        PortView(title: "OUT1", color: aqua, reading: last?.one)
        PortView(title: "OUT2", color: gold, reading: last?.two)
      }
      if radio.authorized && !studio.demo {
        HStack {
          Label("Input", systemImage: "arrow.down.circle").foregroundStyle(aqua)
          Text(number(radio.input?.volts, 2) + " V   " + number(radio.input?.amps, 2) + " A").monospacedDigit()
          Spacer()
          if last == nil {
            Text(session.samples.isEmpty ? "Waiting for output data" : "No recent output data")
              .foregroundStyle(.secondary)
          }
          Button("Export CSV") { studio.export(session, live: true) }.disabled(session.samples.isEmpty)
        }
      }
      VStack(alignment: .leading, spacing: 14) {
        HStack {
          Label("Energy delivered", systemImage: "bolt.circle").font(.headline)
          Spacer()
          Text("This session · Wh").font(.caption).foregroundStyle(.secondary)
        }
        HStack(spacing: 24) {
          metric("OUT1", number(session.oneWh, 3) + " Wh").foregroundStyle(aqua)
          Spacer()
          metric("OUT2", number(session.twoWh, 3) + " Wh").foregroundStyle(gold)
          Spacer()
          metric("Combined", number(session.wattHours, 3) + " Wh")
        }
        GeometryReader { g in
          HStack(spacing: 0) {
            if session.wattHours > 0 {
              aqua.frame(width: g.size.width * CGFloat(session.oneWh / session.wattHours))
              gold
            } else { Color.white.opacity(0.08) }
          }.clipShape(Capsule())
        }.frame(height: 5)
      }.card()
      Curve(samples: session.samples)
      Label(
        "Efficiency and loss are estimates from readings within 2 seconds. Energy skips gaps over 5 seconds.", systemImage: "info.circle"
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
