import AppKit
import UserNotifications

enum PageLayout {
  static let margin: CGFloat = 12
  static let cardSpacing: CGFloat = 16
}

private final class AlertRouter: NSObject, UNUserNotificationCenterDelegate {
  static let shared = AlertRouter()
  @MainActor var openSync: (() -> Void)?
  func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
    withCompletionHandler completionHandler: @escaping () -> Void) {
    if response.notification.request.identifier == "nas.signin" {
      Task { @MainActor in self.openSync?() }
    }
    completionHandler()
  }
  func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
    withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
    completionHandler(notification.request.identifier == "nas.signin" ? [.banner, .list] : [])
  }
}
import SwiftUI

@main
struct CuktechApp: App {
  @AppStorage("appearance") private var appearance = "System"
  private var scheme: ColorScheme? {
    appearance == "Dark" ? .dark : appearance == "Light" ? .light : nil
  }
  init() { UNUserNotificationCenter.current().delegate = AlertRouter.shared }
  @Environment(\.openWindow) private var openMain
  @StateObject private var radio = Radio()
  @StateObject private var studio = Studio()
  var body: some Scene {
    Window("Cuktech", id: "main") {
      Dashboard().environmentObject(radio).environmentObject(studio).disabled(!studio.ready)
        .onAppear {
          AlertRouter.shared.openSync = {
            openMain(id: "main")
            NSApp.activate(ignoringOtherApps: true)
            studio.showSyncSettings()
          }
          radio.saveHistory = { [weak studio] value in studio?.saveLive(value) ?? false }
          radio.savePeriodic = { [weak studio] value, done in studio?.periodic(value,completion:done) }
          radio.savedSessions = { [weak studio] in studio?.recovery() ?? [] }
          studio.radio = radio
          studio.prepare { radio.recoveryStore = .standard; radio.launch(); studio.sync.start(studio) }
        }
        .onChange(of:studio.page) { studio.sync.restartChecks() }
        .onReceive(NotificationCenter.default.publisher(for:NSApplication.didBecomeActiveNotification)) { _ in studio.sync.restartChecks() }
        .onReceive(NSWorkspace.shared.notificationCenter.publisher(for:NSWorkspace.didWakeNotification)) { _ in studio.sync.restartChecks() }
        .onReceive(NotificationCenter.default.publisher(for:NSWindow.didDeminiaturizeNotification)) { _ in studio.sync.restartChecks() }
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.willTerminateNotification)) { _ in CTStoreWindows(); radio.finishRecording() }
        .onReceive(NotificationCenter.default.publisher(for: .showMonitor)) { _ in
          studio.page = .monitor
        }
        .preferredColorScheme(scheme).tint(aqua)
    }.defaultSize(width: 1010, height: 820).windowToolbarStyle(.unifiedCompact(showsTitle:false))
    .commands {
      CommandMenu("Navigate") {
        Button("Open CSV…") { CTOpenGraph() }.keyboardShortcut("o",modifiers:.command)
        Button("Monitor") { studio.page = .monitor }.keyboardShortcut("1",modifiers:.command)
        Button("Recordings") { studio.page = .history }.keyboardShortcut("2",modifiers:.command)
        Button("Settings") { studio.page = .details }.keyboardShortcut("3",modifiers:.command)
      }
    }
    MenuBarExtra {
      QuickPanel().environmentObject(radio).environmentObject(studio).preferredColorScheme(scheme)
    } label: {
      let watts = studio.demo ? studio.session.samples.last?.total : radio.output?.total
      let title = (studio.demo ? "Demo " : "") + number(watts) + " W"
      Image(nsImage: Self.statusImage(title, demo:studio.demo))
        .accessibilityLabel("Cuktech " + title)
    }.menuBarExtraStyle(.window)
  }

  // MenuBarExtra sizes its status item from the label's intrinsic image size.
  private static var cachedStatus:(String,NSImage)?
  private static func statusImage(_ title:String, demo:Bool) -> NSImage {
    if let cachedStatus, cachedStatus.0 == title { return cachedStatus.1 }
    let size = NSSize(width:demo ? 106 : 62,height:18)
    let image = NSImage(size:size,flipped:false) { rect in
      let text = NSAttributedString(string:title,attributes:[
        .font:NSFont.monospacedDigitSystemFont(ofSize:13,weight:.regular),
        .foregroundColor:NSColor.black
      ])
      text.draw(at:NSPoint(x:rect.maxX-text.size().width-2,y:floor((rect.height-text.size().height)/2)))
      return true
    }
    image.isTemplate = true
    cachedStatus = (title,image)
    return image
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
        LabeledContent("Input", value: number(radio.input?.watts) + " W")
        LabeledContent("Combined", value: number(radio.output?.total) + " W")
        LabeledContent("OUT1", value: number(radio.output?.one.watts) + " W")
        LabeledContent("OUT2", value: number(radio.output?.two.watts) + " W")
        LabeledContent("Combined session energy", value: number(radio.live.wattHours,3) + " Wh").foregroundStyle(Ink.output)
      }
      Divider()
      HStack {
        Button("Open Cuktech") {
          openWindow(id: "main")
          NSApp.activate(ignoringOtherApps: true)
        }
        Spacer()
        Button("Quit") { radio.finishRecording(); NSApp.terminate(nil) }
      }
    }.monospacedDigit().padding().frame(width: 280)
  }
}
struct Dashboard: View {
  @EnvironmentObject var radio: Radio
  @EnvironmentObject var studio: Studio
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.colorScheme) private var scheme
  private var connection:some View {
      HStack(spacing:7) {
        if studio.demo { Text("Demo").foregroundStyle(gold) }
        else { ConnectionMenu() }
        if !studio.demo {
          if radio.selected != nil || radio.scanning {
            Button(radio.connected ? "Disconnect" : "Stop") {
              radio.stop()
            }
          } else {
            Button("Scan") { radio.scan() }.buttonStyle(.borderedProminent)
          }
        }
        if studio.demo { Button("Exit demo") { studio.stopDemo() } }
      }.font(.system(size:12,weight:.medium)).controlSize(.small)
       .padding(.horizontal,7).frame(minHeight:28).glassCapsule()
  }
  @State private var availableHeight: CGFloat = 610
  @AppStorage("settings.offset") private var settingsOffset = 0.0
  @State private var settingsSearch = ""
  @State private var settingsWidth: CGFloat = 0
  private var searching: Bool { SettingsQuery(settingsSearch).active }
  @State private var settingsPosition = ScrollPosition(edge:.top)
  @State private var monitorPosition = ScrollPosition(edge:.top)
  @State private var compact = false
  private var navigation:some View {
    HStack(spacing:2) {
      ForEach(Page.allCases,id:\.self) { page in
        Button {
          withAnimation(reduceMotion ? nil : .easeInOut(duration:0.16)) { studio.page = page }
        } label: {
          HStack(spacing:5) {
            Image(systemName:page.symbol).font(.system(size:11,weight:.medium))
            if !compact { Text(page.rawValue).font(.system(size:12,weight:.semibold)) }
          }
            .frame(width:compact ? 41 : 96,height:26).foregroundStyle(studio.page == page ? Color.black : (scheme == .dark ? Midnight.label : Color.primary))
            .background(studio.page == page ? Color(red:0.30,green:0.87,blue:0.90) : .clear,in:Capsule())
            .padding(.vertical,2).contentShape(Rectangle())
        }.buttonStyle(.plain)
          .help(page.rawValue + "  ⌘" + (page == .monitor ? "1" : page == .history ? "2" : "3"))
          .accessibilityLabel(page.rawValue).accessibilityAddTraits(studio.page == page ? .isSelected : [])
      }
    }.padding(.horizontal,2).glassCapsule().fixedSize()
  }
  @ViewBuilder private var notices: some View {
    if radio.scanning {
      if radio.devices.isEmpty {
        Text("Power the cable and disconnect other Bluetooth clients.").foregroundStyle(TileInk.secondary)
      }
      ForEach(radio.devices) { device in
        HStack {
          Label(
            "C2C615U · " + String(device.id.uuidString.prefix(6)),
            systemImage: "cable.connector")
          Text(device.beacon == nil ? "Name only" : "Product 30415")
          Spacer()
          Text("\(device.signal) dBm")
            Button("Connect") {
              radio.connect(device)
              studio.page = .monitor
            }
        }.card()
      }
    }
    if studio.demo {
      Label(
        "Demo • Simulated values only. Save samples before exiting.", systemImage: "flask"
      ).foregroundStyle(gold)
    } else if studio.page == .monitor {
      if radio.connected && !radio.authorized {
        AccessPanel().id(radio.selected?.id)
      } else if !radio.connected {
        Label(radio.status == "Ready to scan" || radio.status == "Disconnected" ? "Choose Scan to find your cable." : radio.status,systemImage:"info.circle")
          .foregroundStyle(TileInk.secondary)
      }
    }
  }

  var body: some View {
    VStack(spacing:0) {
      if studio.sync.needsSignIn {
        Button("NAS sync paused · Sign in again") { studio.showSyncSettings() }
          .buttonStyle(.borderless).foregroundStyle(.orange).padding(.vertical, 6)
      }
      if studio.page == .history {
        SessionsPanel { notices }.onAppear { radio.checkpoint() }
      } else {
        if studio.page == .details {
          SettingsToolbar(search:$settingsSearch)
            .frame(maxWidth:settingsWidth > 0 ? settingsWidth : .infinity)
            .padding(.horizontal,PageLayout.margin).padding(.top,8).padding(.bottom,2)
            .frame(maxWidth:.infinity,alignment:.leading)
        }
        ScrollViewReader { proxy in
          ScrollView {
            VStack(alignment: .leading, spacing: PageLayout.cardSpacing) {
              notices
              if studio.page == .monitor { Monitor(availableHeight:availableHeight) } else {
                PreferencesPanel(query:SettingsQuery(settingsSearch))
                  .environment(\.settingsSearch,settingsSearch)
                  .onGeometryChange(for:CGFloat.self) { $0.size.width } action: { settingsWidth = $0 }
              }
            }.padding(.top,10).padding(.bottom,20)
              .padding(.horizontal,PageLayout.margin)
          }.scrollPosition(studio.page == .details ? $settingsPosition : $monitorPosition).id(studio.page)
          .clipped()
          .scrollEdgeEffectHidden(true,for:.top)
          .onAppear {
            if studio.page == .details && !studio.revealSync && !searching { settingsPosition.scrollTo(y:settingsOffset) }
          }
          .onScrollPhaseChange { _, phase, context in
            if studio.page == .details && !searching && phase == .idle {
              settingsOffset = max(0,context.geometry.contentOffset.y + context.geometry.contentInsets.top)
            }
          }
          .onChange(of: settingsSearch) { _, _ in
            guard studio.page == .details, !studio.revealSync else { return }
            settingsPosition.scrollTo(y:searching ? 0 : settingsOffset)
          }
          .onChange(of: studio.revealSync, initial: true) { _, reveal in
            if reveal {
              settingsSearch = ""
              DispatchQueue.main.async {
                proxy.scrollTo("nas.settings", anchor: .top)
                studio.revealSync = false
              }
            }
          }
        }
      }
    }
      .foregroundStyle(TileInk.primary)
      .frame(minWidth:860,minHeight:610)
      .background((scheme == .dark ? Midnight.window : Color(nsColor:.windowBackgroundColor)).ignoresSafeArea())
      .onGeometryChange(for:CGFloat.self) { $0.size.height } action: { availableHeight = $0 }
      .onGeometryChange(for:Bool.self) { $0.size.width < 970 } action: { compact = $0 }
      .toolbarBackgroundVisibility(.hidden,for:.windowToolbar)
      .toolbar {
        ToolbarItem(placement:.navigation) {
          HStack(spacing:6) {
            Image(nsImage: NSApplication.shared.applicationIconImage).resizable().scaledToFit().frame(width:26,height:26)
            Text("Cuktech").font(.system(size:13,weight:.semibold)).foregroundStyle(TileInk.primary)
            Text("C2C615U  ·  v0.26.51").font(.system(size:11)).foregroundStyle(TileInk.secondary)
          }.fixedSize()
        }.sharedBackgroundVisibility(.hidden)
        ToolbarItem(placement:.principal) { navigation }.sharedBackgroundVisibility(.hidden)
        ToolbarSpacer(.flexible,placement:.primaryAction)
        ToolbarItem(placement:.primaryAction) { connection }.sharedBackgroundVisibility(.hidden)
      }
      .transaction { if reduceMotion { $0.disablesAnimations = true } }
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

struct ConnectionMenu: View {
  @EnvironmentObject var radio: Radio
  @State private var open = false
  private var tint: Color {
    switch radio.connection {
    case .live: return .green
    case .failed: return .red
    case .stale: return .orange
    case .offline: return .gray
    default: return .yellow
    }
  }
  var body: some View {
    Button { open.toggle() } label: {
      HStack(spacing:5) {
        Circle().fill(tint).frame(width:7,height:7)
        Text(radio.connection.rawValue)
        Image(systemName:"chevron.down").font(.caption)
      }.padding(.horizontal,4).frame(minHeight:28).contentShape(Rectangle())
        
    }.buttonStyle(.plain).fixedSize()
      .popover(isPresented:$open,arrowEdge:.bottom) {
        VStack(alignment:.leading,spacing:10) {
          Label(radio.authorized ? "Authenticated" : radio.status,
                systemImage:radio.authorized ? "lock.fill" : "antenna.radiowaves.left.and.right").font(.headline)
          if radio.connected && radio.firmware != "—" && !radio.firmware.isEmpty {
            Text("Firmware " + radio.firmware).monospacedDigit()
          }
          if radio.authorized {
            if let last = radio.live.samples.last {
              Text("Last output " + last.time.formatted(date:.omitted,time:.standard)).monospacedDigit()
            } else { Text("Waiting for first reading") }
            if radio.connection == .stale {
              Text("No fresh output for 15 seconds. Refresh or reconnect the cable.").foregroundStyle(.orange)
            }
            Divider()
            Button { radio.refresh() } label: { Label("Refresh",systemImage:"arrow.clockwise") }
              .disabled(radio.busy)
          } else if radio.connected {
            Text(radio.access)
            Button("Open authorization") {
              open = false
              NotificationCenter.default.post(name:.showMonitor,object:nil)
            }
          }
        }.frame(width:235,alignment:.leading).fixedSize(horizontal:false,vertical:true).padding(16)
      }
    if radio.connected {
      HStack(spacing:4) {
        HStack(alignment:.bottom,spacing:2) {
          ForEach(1...4,id:\.self) { n in
            RoundedRectangle(cornerRadius:1)
              .fill(Color.primary.opacity(n <= radio.signalBars ? 0.75 : 0.16))
              .frame(width:3,height:CGFloat(2*n+2))
          }
        }.accessibilityHidden(true)
        Text(radio.signal.map { "\($0) dBm" } ?? "— dBm").readingColumn(58,alignment:.leading)
      }.foregroundStyle(TileInk.secondary).fixedSize().help("Bluetooth signal strength")
    }
  }
}
