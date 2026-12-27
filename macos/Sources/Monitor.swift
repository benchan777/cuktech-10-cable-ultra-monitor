import AppKit
import SwiftUI
import Charts

func adaptive(_ dark:Color, _ red:Double,_ green:Double,_ blue:Double) -> Color {
  let night = NSColor(dark)
  let day = NSColor(srgbRed:red,green:green,blue:blue,alpha:1)
  return Color(nsColor:NSColor(name:nil) { look in
    let isDark = look.bestMatch(from:[.darkAqua,.aqua]) == .darkAqua
    let color = isDark ? night : day
    if look.name == .accessibilityHighContrastAqua || look.name == .accessibilityHighContrastDarkAqua {
      return color.blended(withFraction:0.22,of:isDark ? .white : .black) ?? color
    }
    return color
  })
}
let aqua = adaptive(Midnight.rgb(0x38DCE6),0,0.41,0.44)
let gold = adaptive(Midnight.rgb(0xFFC043),0.53,0.34,0)
enum Midnight {
  static func rgb(_ hex:Int) -> Color {
    Color(.sRGB,red:Double(hex >> 16)/255,green:Double(hex >> 8 & 255)/255,blue:Double(hex & 255)/255)
  }
  static let window = rgb(0x0D131A)
  static let card = rgb(0x171F28)
  static let raised = rgb(0x1D2732)
  static let first = rgb(0x12252B)
  static let second = rgb(0x252321)
  static let border = rgb(0x2A3541)
  static let label = rgb(0xE6EBF0)
  static let detail = rgb(0x98A6B5)
}

enum TileInk: ShapeStyle {
  case primary, secondary, raised, header
  func resolve(in env:EnvironmentValues) -> some ShapeStyle {
    let dark = env.colorScheme == .dark
    let standard = dark && env.colorSchemeContrast != .increased
    switch self {
    case .primary: return standard ? AnyShapeStyle(Midnight.label) : AnyShapeStyle(Color.primary)
    case .secondary: return standard ? AnyShapeStyle(Midnight.detail) : AnyShapeStyle(HierarchicalShapeStyle.secondary)
    case .raised: return AnyShapeStyle(dark ? Midnight.raised : Color(nsColor:.controlBackgroundColor))
    case .header: return dark ? AnyShapeStyle(Midnight.raised) : AnyShapeStyle(BackgroundStyle())
    }
  }
}

private struct NestedSurface: EnvironmentKey { static let defaultValue = false }
private extension EnvironmentValues {
  var nestedSurface:Bool {
    get { self[NestedSurface.self] }
    set { self[NestedSurface.self] = newValue }
  }
}

struct CardSurface: ViewModifier {
  @Environment(\.colorSchemeContrast) var contrast
  @Environment(\.accessibilityReduceTransparency) var opaque
  @Environment(\.colorScheme) var scheme
  @Environment(\.nestedSurface) private var nested
  let tint: Color
  let verticalPadding: CGFloat
  private var fill:Color {
    if tint == aqua { return Midnight.first }
    if tint == gold { return Midnight.second }
    return nested ? Midnight.raised : Midnight.card
  }
  func body(content:Content) -> some View {
    let shape = RoundedRectangle(cornerRadius:20,style:.continuous)
    let strong = contrast == .increased
    content.environment(\.nestedSurface,true)
      .containerShape(shape)
      .padding(.horizontal,18).padding(.vertical,verticalPadding)
      .frame(maxWidth:.infinity,alignment:.leading)
      .background {
        if scheme == .dark {
          shape.fill(fill)
            .overlay(shape.strokeBorder(strong ? Color.white.opacity(0.55) : Midnight.border,lineWidth:strong ? 1.5 : 1))
        } else {
          shape.fill(Color.white.opacity(opaque || strong ? 1 : 0.96))
            .overlay(shape.fill(LinearGradient(colors:[tint.opacity(0.09),.clear],startPoint:.topLeading,endPoint:.bottomTrailing)))
            .overlay(shape.strokeBorder(Color.primary.opacity(strong ? 0.5 : 0.085),lineWidth:strong ? 1.5 : 1))
        }
      }
  }
}
struct CapsuleSurface: ViewModifier {
  @Environment(\.accessibilityReduceTransparency) var opaque
  @Environment(\.colorSchemeContrast) var contrast
  func body(content:Content) -> some View {
    if opaque || contrast == .increased {
      content.background(TileInk.raised,in:Capsule())
        .overlay(Capsule().strokeBorder(Color.primary.opacity(0.55)))
    } else { content.glassEffect(.regular,in:.capsule) }
  }
}
private struct GlassAction:ViewModifier {
  @Environment(\.isEnabled) private var enabled
  @Environment(\.colorSchemeContrast) private var contrast
  @State private var inside = false
  func body(content:Content) -> some View {
    content.buttonStyle(.glass)
      .overlay {
        if inside && enabled {
          Capsule().strokeBorder(contrast == .increased ? Color.primary : aqua.opacity(0.7),
                                 lineWidth:contrast == .increased ? 2 : 1)
            .allowsHitTesting(false).accessibilityHidden(true)
        }
      }
      .onHover { inside = $0 }
  }
}
extension View {
  func glassAction() -> some View { modifier(GlassAction()) }
  @ViewBuilder func recordingField(search:Bool = false) -> some View {
    self.textFieldStyle(.roundedBorder).textInputBorderShape(search ? .capsule : .roundedRectangle)
  }
  func card(tint:Color = .clear, verticalPadding:CGFloat = 18) -> some View {
    modifier(CardSurface(tint:tint,verticalPadding:verticalPadding))
  }
  func glassCapsule() -> some View { modifier(CapsuleSurface()) }
}
func number(_ x: Double?, _ places: Int = 1) -> String {
  guard let x else { return "—" }
  return x.formatted(.number.precision(.fractionLength(places)))
}
extension View {
  func readingColumn(_ width: CGFloat, alignment: Alignment = .trailing) -> some View {
    self.monospacedDigit().lineLimit(1).minimumScaleFactor(0.75)
      .frame(width:width,alignment:alignment)
  }
}

struct PortView: View {
  @EnvironmentObject var studio: Studio
  let title: String
  let color: Color
  let reading: Port?
  let energy: Double
  @EnvironmentObject var radio: Radio
  var body: some View {
    VStack(spacing: 4) {
      HStack(spacing: 8) {
        Label(title, systemImage:"cable.connector").font(.headline).foregroundStyle(color).fixedSize()
        if !studio.demo && radio.authorized {
          Divider().frame(height: 15)
          DeviceRow(index:title == "OUT1" ? 0 : 1, color:color, powered:(reading?.volts ?? 0) > 0.5)
            .frame(minWidth:178,maxWidth:.infinity)
        } else { Spacer() }
      }
      HStack(alignment:.firstTextBaseline,spacing:5) {
        Text(number(reading?.watts)).font(.system(size:32,weight:.semibold,design:.rounded))
          .contentTransition(.numericText())
        Text("W").font(.system(size:21,weight:.semibold,design:.rounded)).foregroundStyle(color)
        Spacer()
        Text(number(reading?.volts) + " V").foregroundStyle(Ink.voltage).readingColumn(88)
      }
      HStack(alignment:.firstTextBaseline) {
        Text(number(energy,3) + " Wh").foregroundStyle(color)
          .readingColumn(150,alignment:.leading).help("Session energy")
        Spacer()
        Text(number(reading?.amps,2) + " A").foregroundStyle(Ink.current).readingColumn(88)
      }
    }.font(.title3.weight(.medium)).monospacedDigit().lineLimit(1)
      .card(tint:color,verticalPadding:12)
  }
}

// Only the collapsed state makes the full card a button.
struct CollapsedMonitorCard<Summary:View>: View {
  let title:String
  @Binding var expanded:Bool
  @ViewBuilder var summary: () -> Summary
  var body: some View {
    Button { expanded = true } label: {
      HStack(spacing:9) {
        Image(systemName:"chevron.right").frame(width:20,height:24)
        Text(title).font(.headline)
        Spacer()
        summary()
      }.card().contentShape(Rectangle())
    }.buttonStyle(.plain).accessibilityLabel("Expand " + title.lowercased())
  }
}

struct CollapseMonitorCard: View {
  let title:String
  @Binding var expanded:Bool
  var body: some View {
    Button { expanded = false } label: {
      Image(systemName:"chevron.down").frame(width:20,height:24).contentShape(Rectangle())
    }.buttonStyle(.plain).accessibilityLabel("Collapse " + title.lowercased())
  }
}

struct Sparkline:View {
  let samples:[Sample]
  var body: some View {
    Canvas { context,size in
      guard let start = samples.first, let end = samples.last else { return }
      let span = end.interval(after:start)
      guard span.isFinite, span > 0 else { return }
      let peak = samples.reduce(0.01) { max($0, $1.one.watts, $1.two.watts) }
      // Mark the empty span without drawing a trace across missing data.
      for gap in samples.previewBreaks {
        let width = (gap.upperBound-gap.lowerBound)*size.width
        guard width >= 4 else { continue }
        let x = gap.lowerBound*size.width
        let band = CGRect(x:x,y:1,width:width,height:size.height-2)
        context.fill(Path(roundedRect:band,cornerRadius:3),with:.color(.secondary.opacity(0.14)))
        if width >= 32 {
          let text = Text("Gap").font(.caption2).foregroundColor(.secondary)
          context.draw(text,at:CGPoint(x:band.midX,y:band.midY))
        }
      }
      for first in [true,false] {
        var line = Path()
        for (i,s) in samples.enumerated() {
          let watts = first ? s.one.watts : s.two.watts
          let p = CGPoint(x:s.interval(after:start)/span*size.width,y:(1-watts/peak)*(size.height-2))
          if i == 0 || s.interrupted == true { line.move(to:p) }
          else { line.addLine(to:p) }
        }
        context.stroke(line,with:.color(first ? aqua : gold),lineWidth:1.5)
      }
    }.accessibilityHidden(true)
  }
}

// Observe only wheel events inside the visible live graph. Swift Charts retains hover handling.
private struct WheelZoom: NSViewRepresentable {
  let adjust: (Double) -> Void
  final class Surface: NSView {
    var adjust: ((Double) -> Void)?
    var monitor: Any?
    override func hitTest(_ point: NSPoint) -> NSView? { nil }
    func attach() {
      monitor = NSEvent.addLocalMonitorForEvents(matching: .scrollWheel) { [weak self] event in
        guard let self, let window = self.window, event.window === window,
              !self.isHiddenOrHasHiddenAncestor, window.attachedSheet == nil,
              let content = window.contentView else { return event }
        let card = self.convert(self.bounds.intersection(self.visibleRect), to:nil)
        let viewport = content.convert(content.visibleRect, to:nil).intersection(window.contentLayoutRect)
        guard LiveZoom.accepts(pointer: window.mouseLocationOutsideOfEventStream,
                               location: event.locationInWindow, card: card, viewport: viewport,
                               dx: event.scrollingDeltaX, dy: event.scrollingDeltaY) else { return event }
        if event.momentumPhase.isEmpty {
          let delta = Double(event.scrollingDeltaY) / (event.hasPreciseScrollingDeltas ? 32 : 1)
          self.adjust?(max(-4,min(4,delta)))
        }
        return nil
      }
    }
  }
  func makeNSView(context: Context) -> Surface {
    let view = Surface()
    view.attach()
    return view
  }
  func updateNSView(_ view: Surface, context: Context) { view.adjust = adjust }
  static func dismantleNSView(_ view: Surface, coordinator: ()) {
    if let monitor = view.monitor { NSEvent.removeMonitor(monitor) }
    view.monitor = nil
  }
}

// Keep the preset geometry independent of telemetry and custom zoom labels.
private struct GraphRange: View, Equatable {
  let seconds: Int
  let duration: String
  var choices = [60,300,900]
  let select: (Int) -> Void
  static func == (lhs: Self, rhs: Self) -> Bool { lhs.seconds == rhs.seconds && lhs.choices == rhs.choices }


  var body: some View {
    HStack(spacing:6) {
      if !choices.contains(seconds) {
        Text(duration).font(.caption.monospacedDigit()).frame(width:66,alignment:.trailing)
      }
      HStack(spacing:0) {
        ForEach(choices,id:\.self) { t in
          let active = seconds == t
          Button { select(t) } label: {
            Text(t == 0 ? "All" : "\(t/60) min").font(.system(size:12,weight:.medium))
              .frame(width:56,height:24)
              .foregroundStyle(active ? Color.black : Color.primary)
              .background(active ? Color(red:0.30,green:0.87,blue:0.90) : .clear,in:Capsule())
              .contentShape(Rectangle())
          }.buttonStyle(.plain)
            .accessibilityAddTraits(active ? .isSelected : [])
        }
      }.padding(3).frame(width:CGFloat(choices.count*56+6),height:30).glassCapsule()
    }.fixedSize().transaction { $0.animation = nil }
  }
}

struct RecordingIndicator: View {
  let status: String
  let active: Bool

  var body: some View {
    HStack(spacing:6) {
      Circle().frame(width:7,height:7).accessibilityHidden(true)
      Text(status)
    }.font(.body).foregroundStyle(active ? Ink.efficiency : Color.primary.opacity(0.82))
  }
}

struct Curve:View {
  let session:Session
  var reset:(()->Void)? = nil
  @AppStorage("graphKind") private var kind = GraphKind.power
  @State private var visible = true
  @AppStorage("liveGraphExpanded") private var expanded = true
  @EnvironmentObject private var radio: Radio
  @EnvironmentObject private var studio: Studio
  private var recordingBadge: some View {
    let live = radio.connection == .live && !session.samples.isEmpty && !studio.demo
    let status = studio.demo ? "Demo" : live ? radio.activityLabel : radio.authorized ? "Waiting" : "Stopped"
    return HStack(spacing:5) {
      RecordingIndicator(status:status,active:live && radio.recordingActive)
      if studio.demo || radio.recordingActive { Text(recordingDuration(session.duration)).monospacedDigit().foregroundStyle(TileInk.secondary) }
    }.font(.caption.weight(.medium)).fixedSize()
  }
  @State private var pinned:(PlotKey,GraphWindow,[GraphRow],Date)?
  @State private var cache = PlotCache()
  var plotHeight:CGFloat = 160
  @AppStorage("monitor.span") private var liveSpan = 60.0
  @State private var historySpan = 60.0
  private var span: Double {
    get { history ? historySpan : liveSpan }
    nonmutating set { if history { historySpan = newValue } else { liveSpan = newValue } }
  }
  @State private var showAll = true
  @AppStorage("monitor.all") private var liveAll = false
  var history = false
  private var fullSpan: Double {
    let first = min(session.samples.origin?.time ?? .distantFuture, session.signals.origin?.time ?? .distantFuture)
    let last = max(session.samples.last?.time ?? .distantPast, session.signals.last?.time ?? .distantPast)
    return max(0,last.timeIntervalSince(first))
  }
  private var seconds: Int {
    (history ? showAll : liveAll) ? 0 : Int(span.rounded())
  }
  private var durationLabel: String {
    seconds % 60 == 0 ? "\(seconds/60) min" : (seconds < 60 ? "\(seconds) s" : "\(seconds/60)m \(seconds%60)s")
  }
  @State private var confirming = false
  private var empty:Bool { session.samples.isEmpty && session.signals.isEmpty }
  var body:some View {
    Group {
      if !history && !expanded {
        CollapsedMonitorCard(title:"Live graph",expanded:$expanded) { recordingBadge }
      } else {
        graphCard
      }
    }
      .onChange(of:kind) { pinned = nil }
      .onChange(of:session.id) { pinned = nil }
      .onChange(of:expanded) { pinned = nil }
      .onReceive(NotificationCenter.default.publisher(for:NSWindow.didChangeOcclusionStateNotification)) { event in
        guard let window = event.object as? NSWindow, window.title == "Cuktech" else { return }
        visible = window.occlusionState.contains(.visible)
      }
  }
  private var graphCard:some View {
    VStack(spacing:12) {
      HStack(spacing:9) {
        if !history { CollapseMonitorCard(title:"Live graph",expanded:$expanded) }
        Picker("Measurement",selection:$kind) {
          ForEach(GraphKind.allCases,id:\.self) { option in
            let name = option == .energy ? "Energy" : option == .signal ? "Signal" : option.rawValue
            Text(name + " (" + option.unit + ")").tag(option)
          }
        }.pickerStyle(.menu).labelsHidden().frame(width:140)
          .accessibilityLabel("Graph measurement").accessibilityValue(kind.rawValue + " in " + kind.unit)
          .help("Choose a measurement").recordingControl()
        if kind != .signal {
          ForEach(["OUT1","OUT2"],id:\.self) { port in
            Label(port,systemImage:"circle.fill").foregroundStyle(port == "OUT1" ? aqua : gold).font(.caption)
          }
        }
        Spacer(minLength:2)
        if pinned != nil { Button("Latest") { pinned = nil }.glassAction() }
        if !history {
          recordingBadge
          if let current = radio.currentRecording, !studio.demo {
            Button { studio.openCurrent(current) } label: {
              Label("Open recording graph",systemImage:"arrow.up.left.and.arrow.down.right").labelStyle(.iconOnly)
            }.glassAction().help("Open recording graph in a separate window")
          }
        }
        if let reset {
          Button { confirming = true } label: { Label("Reset Session",systemImage:"arrow.counterclockwise").labelStyle(.iconOnly) }.help("Reset Session")
            .glassAction().disabled(empty)
            .confirmationDialog("Save this recording and start a new session?",isPresented:$confirming,titleVisibility:.visible) {
              Button("Save and Reset") { reset() }
              Button("Cancel",role:.cancel) {}
            } message: {
              Text("The current recording will be saved in Recordings. All energy totals, sampling statistics and graphs will start over. The cable stays connected and authenticated.")
            }
        }
        let choices = history ? historyRanges(fullSpan) : [60,300,900,0]
        if choices.count > 1 {
          GraphRange(seconds:seconds,duration:durationLabel,choices:choices) { value in
            pinned = nil
            if history { showAll = value == 0 } else { liveAll = value == 0 }
            if value > 0 { span = Double(value) }
          }.equatable().recordingControl()
        }
      }
      if visible {
      let plot = pinned.map { ($0.0,$0.1,$0.2) } ?? cache.get(session,kind,seconds)
      MeasurementPlot(key:plot.0,rendered:plot.2,window:plot.1,history:history,
                      waiting:!history && !studio.demo && !radio.recordingActive && pinned == nil,plotHeight:plotHeight,fixed:pinned?.3) { time in
        pinned = (plot.0,plot.1,plot.2,time)
      }.equatable()
        .id(kind)
        .accessibilityHint(history ? "" : "Scroll over the graph card to zoom. Select a range to reset.")
      } else { Color.clear.frame(height:history ? 190 : plotHeight) }
    }.card()
      .background {
        if visible && !history && expanded {
          GeometryReader { geometry in
            WheelZoom { steps in
              pinned = nil
              span = LiveZoom.adjust(liveAll ? fullSpan : span,steps:steps)
              liveAll = false
            }.frame(width:geometry.size.width,height:geometry.size.height)
          }
        }
      }
  }
}

struct MeasurementPlot:View,Equatable {
  let key:PlotKey
  let rendered:[GraphRow]
  static func ==(lhs:Self,rhs:Self) -> Bool { lhs.key == rhs.key && lhs.waiting == rhs.waiting && lhs.plotHeight == rhs.plotHeight && lhs.history == rhs.history && lhs.fixed == rhs.fixed }
  let window:GraphWindow
  let history:Bool
  let waiting:Bool
  let plotHeight: CGFloat
  let fixed:Date?
  let pin:(Date)->Void
  @State private var pointer:Date?
  @Environment(\.accessibilityReduceMotion) var reduce
  @Environment(\.colorSchemeContrast) var contrast
  private var kind:GraphKind { window.kind }
  private var firstColor:Color { kind == .signal ? Ink.input : aqua }
  private func value(_ v:Double) -> String { number(v,kind.decimals) + " " + kind.unit }
  private func tooltip(_ row:GraphRow) -> some View {
    VStack(alignment:.leading,spacing:3) {
      Text(row.time.formatted(date:.omitted,time:.standard))
      Text((kind == .signal ? "Signal   " : "OUT1   ") + value(row.one)).foregroundStyle(firstColor)
      if let second = row.two { Text("OUT2   " + value(second)).foregroundStyle(gold) }
    }.font(.callout).readingColumn(152,alignment:.leading).padding(9).background(TileInk.raised,in:RoundedRectangle(cornerRadius:10))
  }
  var body:some View {
    let target = fixed ?? pointer
    let gap = target.flatMap { window.gap(at:$0) }
    let focus = gap == nil ? target.flatMap { window.nearest($0) } : nil
    Chart {
      trace(first:true)
      if kind != .signal { trace(first:false) }
      if let gap, let target {
        RuleMark(x:.value("Time",target)).foregroundStyle(TileInk.secondary)
          .annotation(position:target < window.start.addingTimeInterval(window.end.timeIntervalSince(window.start)/2) ? .trailing : .leading,
                      alignment:.center,spacing:12,overflowResolution:.init(x:.fit(to:.chart),y:.fit(to:.chart))) {
            VStack(alignment:.leading,spacing:3) {
              Text(number(gap.duration,3) + " s gap").bold()
              Text(gap.start.formatted(date:.omitted,time:.standard) + " – " + gap.end.formatted(date:.omitted,time:.standard))
              if let wh = gap.estimatedWh {
                Text("Combined · " + number(wh,4) + " Wh estimated and included")
              } else { Text("Excluded from energy totals") }
            }.font(.callout).frame(maxWidth:220,alignment:.leading).padding(9).background(TileInk.raised,in:RoundedRectangle(cornerRadius:10))
          }
      } else if let focus {
        let roomOnRight = window.end.timeIntervalSince(focus.time) >= focus.time.timeIntervalSince(window.start)
        RuleMark(x:.value("Time",focus.time)).foregroundStyle(TileInk.secondary)
          .annotation(position:roomOnRight ? .trailing : .leading,alignment:.center,spacing:12,
                      overflowResolution:.init(x:.fit(to:.chart),y:.fit(to:.chart))) { tooltip(focus) }
        PointMark(x:.value("Time",focus.time),y:.value(kind.unit,focus.one)).foregroundStyle(firstColor)
        if let second = focus.two {
          PointMark(x:.value("Time",focus.time),y:.value(kind.unit,second)).foregroundStyle(gold)
        }
      }
    }.chartYScale(domain:window.displayBounds(waiting:waiting)).chartXScale(domain:window.start...window.end)
    .chartYAxis {
      AxisMarks(position:.leading,values:.automatic(desiredCount:5)) { mark in
        AxisGridLine(stroke:StrokeStyle(dash:[3,4])).foregroundStyle(Color.primary.opacity(contrast == .increased ? 0.5 : 0.14))
        AxisValueLabel {
          if let tick = mark.as(Double.self) {
            Text(tick,format:.number.precision(.fractionLength(0...6))).readingColumn(58)
          }
        }
      }
    }.chartXAxis {
      AxisMarks(values:window.timeTicks) { mark in
        if let tick = mark.as(Date.self) {
          let anchor:UnitPoint = tick == window.start ? .topLeading : (tick == window.end ? .topTrailing : .top)
          AxisValueLabel(anchor:anchor) {
            Text(tick,format:.dateTime.hour().minute().second()).fixedSize()
          }
        }
      }
    }
    .chartOverlay { proxy in
      GeometryReader { geo in
        Rectangle().fill(.clear).contentShape(Rectangle()).onContinuousHover { phase in
          guard fixed == nil else { pointer = nil; return }
          guard case .active(let point) = phase,let anchor = proxy.plotFrame,geo[anchor].contains(point) else { pointer = nil; return }
          pointer = proxy.value(atX:point.x-geo[anchor].minX,as:Date.self)
        }.onTapGesture { point in
          guard !history, let anchor = proxy.plotFrame, geo[anchor].contains(point),
            let time = proxy.value(atX:point.x-geo[anchor].minX,as:Date.self) else { return }
          pointer = nil
          if window.gap(at:time) != nil { pin(time) }
          else if let sample = window.nearest(time) { pin(sample.time) }
        }
      }
    }.frame(height:history ? 190 : plotHeight)
      .animation(reduce || pointer != nil ? nil : .easeOut(duration:0.2),value:window.end)
      .overlay {
        if window.rows.isEmpty {
          Text(kind == .signal ? "No Bluetooth signal samples in this range" : "No measurements in this range").foregroundStyle(TileInk.secondary)
        }
      }
  }
  @ChartContentBuilder private func trace(first:Bool) -> some ChartContent {
    let color = first ? firstColor : gold
    let port = kind == .signal ? "Signal" : first ? "OUT1" : "OUT2"
    ForEach(rendered) { row in
      let series = port + String(row.segment)
      let y = first ? row.one : row.two ?? 0
      AreaMark(x:.value("Time",row.time),yStart:.value(kind.unit,window.bounds.lowerBound),yEnd:.value(kind.unit,y),series:.value("Output",series))
        .foregroundStyle(LinearGradient(colors:[color.opacity(0.19),color.opacity(0.01)],startPoint:.top,endPoint:.bottom))
      LineMark(x:.value("Time",row.time),y:.value(kind.unit,y),series:.value("Output",series))
        .foregroundStyle(color).lineStyle(StrokeStyle(lineWidth:contrast == .increased ? 3 : 2,dash:!first && contrast == .increased ? [6,3] : []))
      if kind == .signal || window.rows.count == 1 {
        PointMark(x:.value("Time",row.time),y:.value(kind.unit,y)).symbolSize(11).foregroundStyle(color)
      }
    }
  }
}
struct Monitor: View {
  let availableHeight: CGFloat
  @AppStorage("cableSettingsExpanded") private var cableOpen = true
  @AppStorage("monitor.sampling") private var sampling = false
  private var height:CGFloat {
    min(400,max(160,availableHeight - 665 - (cableOpen ? 305 : 0) - (sampling ? 155 : 0)))
  }
  @EnvironmentObject var studio: Studio
  @EnvironmentObject var radio: Radio
  var body: some View {
    let session = studio.demo ? studio.session : radio.live
    let last = studio.demo ? session.samples.last : radio.output
    VStack(spacing: PageLayout.cardSpacing) {
      HStack(spacing: 16) {
        metric("Combined output", number(last?.total), Ink.output, watts:true)
        Divider()
        metric("Combined session energy",number(session.wattHours,3) + " Wh",Ink.energy)
        if studio.demo {
          Button("Save session") { studio.saveSession(); studio.page = .history }.disabled(last == nil)
        } else {
          Divider()
          metric("Input", number(radio.input?.watts), Ink.input, watts:true)
          Divider()
          metric("Input voltage", number(radio.input?.volts,2) + " V", Ink.voltage)
          Divider()
          metric("Input current", number(radio.input?.amps,2) + " A", Ink.current)
        }
      }.fixedSize(horizontal:false,vertical:true).card()
      HStack(spacing: 16) {
        PortView(title: "OUT1", color: aqua, reading: last?.one, energy: session.oneWh)
        PortView(title: "OUT2", color: gold, reading: last?.two, energy: session.twoWh)
      }
      if radio.authorized && !studio.demo {
        Curve(session:session,reset:{
          if !radio.resetSession(expected:session.id) && studio.issue == nil {
            studio.issue = "The session could not be saved or the connection changed. No reset was performed."
          }
        },plotHeight:height).id(session.id)
      } else { Curve(session:session,plotHeight:height) }
      if studio.demo || radio.authorized {
        ControlsPanel()
        if !studio.demo { EnergySummary(session:session,showLive:true).card() }
      }
    }
  }
  func metric(_ label:String,_ value:String,_ color:Color, watts:Bool = false) -> some View {
    VStack(alignment:.leading,spacing:5) {
      Text(label).font(.headline).foregroundStyle(TileInk.secondary)
        .lineLimit(1).minimumScaleFactor(0.7)
      HStack(alignment:.firstTextBaseline,spacing:4) {
        Text(value).font(.system(size:26,weight:.semibold,design:.rounded))
        if watts { Text("W").font(.system(size:18,weight:.semibold,design:.rounded)) }
      }.foregroundStyle(color)
    }.monospacedDigit().lineLimit(1).minimumScaleFactor(0.8)
      .frame(minWidth:0,maxWidth:.infinity,alignment:.leading)
  }
}

enum Ink {
  static let output = adaptive(Midnight.rgb(0x38DCE6),0.0/255,98.0/255,112.0/255)
  static let energy = adaptive(Midnight.rgb(0xD5B4FF),103.0/255,53.0/255,162.0/255)
  static let input = adaptive(Midnight.rgb(0x81AFFF),36.0/255,78.0/255,176.0/255)
  static let voltage = adaptive(Midnight.rgb(0x76ED91),0.0/255,101.0/255,59.0/255)
  static let current = adaptive(Midnight.rgb(0xFF974A),133.0/255,73.0/255,0.0/255)
  static let efficiency = adaptive(Color(red:0.40, green:0.90, blue:0.68),0.01,0.42,0.26)
  static let loss = adaptive(Color(red:1, green:0.75, blue:0.38),0.62,0.31,0.01)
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
            Text(radio.names[device.code] ?? device.name).lineLimit(1).minimumScaleFactor(0.8)
            Image(systemName: "pencil").foregroundStyle(TileInk.secondary)
          }
        }.buttonStyle(.plain).help((radio.names[device.code] ?? device.name) + " · Rename device")
      } else {
        Text((radio.sockets[index].attached ?? powered) ? "Connected device" : "No device")
          .foregroundStyle(TileInk.secondary)
      }
      Spacer(minLength:0)
      Group {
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
            Text("\(level)%").readingColumn(37)
          }.fixedSize().accessibilityElement(children: .ignore).accessibilityLabel("Battery \(level) percent")
        } else {
          Color.clear.accessibilityHidden(true)
        }
      }.frame(width:75,height:20)
    }.font(.callout).lineLimit(1).frame(maxWidth:.infinity).frame(height:20)
    .popover(item: $editing) { device in
      DeviceNameEditor(device:device,draft:$draft) { editing = nil }
    }
  }
}

struct DeviceNameEditor: View {
  @EnvironmentObject var radio: Radio
  let device: Accessory
  @Binding var draft: String
  let close: () -> Void
  var body: some View {
      VStack(alignment: .leading, spacing: 12) {
        Text("Device name · " + device.code).font(.headline)
        TextField(device.name, text: $draft)
        Text("Applies to both outputs and all recordings with this USB product ID. Synology sync shares changes and resets. Individual recording names are kept.")
          .font(.caption).foregroundStyle(TileInk.secondary).fixedSize(horizontal: false, vertical: true)
        HStack {
          Button("Reset") { radio.rename(device, to: ""); close() }
          Spacer()
          Button("Cancel") { close() }
          Button("Save") { radio.rename(device, to: draft); close() }
            .keyboardShortcut(.defaultAction)
            .disabled(draft.count > 36 || draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
      }.frame(width:320).padding(18)
  }
}
