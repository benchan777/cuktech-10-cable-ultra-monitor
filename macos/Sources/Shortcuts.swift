import AppIntents
import AppKit

struct OpenCuktech: AppIntent {
  static var title: LocalizedStringResource = "Open Cable Monitor"
  static var openAppWhenRun: Bool = true
  @MainActor func perform() async throws -> some IntentResult {
    NSApp.activate(ignoringOtherApps: true)
    NSApp.windows.first { $0.title == "Cuktech" }?.makeKeyAndOrderFront(nil)
    NotificationCenter.default.post(name: .showMonitor, object: nil)
    return .result()
  }
}
extension Notification.Name {
  static let showMonitor = Notification.Name("CuktechShowMonitor")
}
struct CuktechShortcuts: AppShortcutsProvider {
  static var appShortcuts: [AppShortcut] {
    AppShortcut(
      intent: OpenCuktech(), phrases: ["Open cable monitor in \(.applicationName)"],
      shortTitle: "Cable Monitor", systemImageName: "bolt.circle")
  }
}
