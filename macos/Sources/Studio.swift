import AppKit
import SwiftUI
import UniformTypeIdentifiers

enum Page: String, CaseIterable {
  case monitor = "Monitor"
  case passive = "Passive"
  case controls = "Controls"
  case history = "Sessions"
  case details = "Diagnostics"
  var symbol: String {
    switch self {
    case .monitor: return "waveform.path.ecg"
    case .passive: return "waveform"
    case .controls: return "slider.horizontal.3"
    case .history: return "clock.arrow.circlepath"
    case .details: return "antenna.radiowaves.left.and.right"
    }
  }
}
final class Studio: ObservableObject {
  @Published var page = Page.monitor
  @Published var demo = false
  @Published var controls = Controls()
  @Published var profile: Controls?
  @Published var session = Session()
  @Published var history = [Session]()
  @Published var issue: String?
  private var ticker: Timer?
  private var tick = 0
  private let store = URL.applicationSupportDirectory.appending(path: "Current/Sessions.json")
  init() {
    if let data = UserDefaults.standard.data(forKey: "preset") {
      profile = try? JSONDecoder().decode(Controls.self, from: data)
    }
    if FileManager.default.fileExists(atPath: store.path) {
      do { history = try JSONDecoder().decode([Session].self, from: Data(contentsOf: store)) } catch
      { issue = "Could not load saved sessions." }
    }
  }
  func saveProfile() {
    profile = controls
    UserDefaults.standard.set(try? JSONEncoder().encode(controls), forKey: "preset")
  }
  func startDemo() {
    guard !demo else { return }
    demo = true
    controls = Controls()
    session = Session()
    let now = Date()
    for n in 0...60 { session.add(.example(now.addingTimeInterval(Double(n - 60)), n)) }
    tick = 60
    ticker = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
      guard let self, self.demo else { return }
      self.tick += 1
      self.session.add(.example(Date(), self.tick))
      if self.session.samples.count >= 3600 { self.saveSession() }
    }
  }
  func stopDemo() {
    ticker?.invalidate()
    demo = false
    session = Session()
    controls = Controls()
  }
  func saveLive(_ segment: Session) {
    guard segment.isLive == true, !segment.samples.isEmpty else { return }
    var updated = history.filter { $0.id != segment.id }
    updated.insert(segment, at: 0)
    persist(updated)
  }
  func saveSession() {
    guard demo, !session.samples.isEmpty else { return }
    var updated = history.filter { $0.id != session.id }
    updated.insert(session, at: 0)
    if persist(updated) { session = Session() }
  }
  @discardableResult func persist(_ updated: [Session]) -> Bool {
    do {
      try FileManager.default.createDirectory(
        at: store.deletingLastPathComponent(), withIntermediateDirectories: true)
      try JSONEncoder().encode(updated).write(to: store, options: .atomic)
      history = updated
      return true
    } catch {
      issue = error.localizedDescription
      return false
    }
  }
  func export(_ s: Session, live: Bool = false) {
    let panel = NSSavePanel()
    panel.allowedContentTypes = [.commaSeparatedText]
    panel.nameFieldStringValue = live ? "Cuktech-Power.csv" : "Cuktech-Demo.csv"
    if panel.runModal() == .OK, let url = panel.url {
      do { try s.exportCSV(live: live).write(to: url, atomically: true, encoding: .utf8) } catch {
        issue = error.localizedDescription
      }
    }
  }
}

extension Studio {
  func exportCapture(_ capture: Capture) {
    let panel = NSSavePanel()
    panel.allowedContentTypes = [.commaSeparatedText]
    panel.nameFieldStringValue = "Cuktech-Capture.csv"
    guard panel.runModal() == .OK, let url = panel.url else { return }
    do { try capture.csv.write(to: url, atomically: true, encoding: .utf8) } catch {
      issue = error.localizedDescription
    }
  }
}
