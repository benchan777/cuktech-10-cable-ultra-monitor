import AppIntents
import AppKit

struct OpenCurrent: AppIntent {
  static var title: LocalizedStringResource = "Open Cable Monitor"
  static var openAppWhenRun: Bool = true
  @MainActor func perform() async throws -> some IntentResult {
    NSApp.activate(ignoringOtherApps: true)
    NSApp.windows.first { $0.title == "Current" }?.makeKeyAndOrderFront(nil)
    NotificationCenter.default.post(name: .showMonitor, object: nil)
    return .result()
  }
}
extension Notification.Name {
  static let showMonitor = Notification.Name("CurrentShowMonitor")
}
struct CurrentShortcuts: AppShortcutsProvider {
  static var appShortcuts: [AppShortcut] {
    AppShortcut(
      intent: OpenCurrent(), phrases: ["Open cable monitor in \(.applicationName)"],
      shortTitle: "Cable Monitor", systemImageName: "bolt.circle")
  }
}
