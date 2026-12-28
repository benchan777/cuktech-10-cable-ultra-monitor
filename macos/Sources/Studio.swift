import AppKit
import SwiftUI
import UniformTypeIdentifiers

enum Page: String, CaseIterable {
  case monitor = "Monitor"
  case history = "Recordings"
  case details = "Settings"
  var symbol: String {
    switch self {
    case .monitor: return "waveform.path.ecg"
    case .history: return "clock.arrow.circlepath"
    case .details: return "gearshape"
    }
  }
}
final class Studio: ObservableObject {
  @Published var page = Page.monitor
  @Published var demo = false
  @Published var controls = Controls()
  @Published var profile: Controls?
  @Published var session = Session()
  let libraryResults = RecordingResults()
  @Published var history = [SessionHeader]() {
    didSet { historyOrder = nil; historyIDs = nil; historyParts = nil; libraryResults.invalidate() }
  }
  private var historyParts:[UUID:SessionHeader.Part]?
  private func part(_ id:UUID) -> SessionHeader.Part? {
    if historyParts == nil { historyParts = SessionHeader.parts(history) }
    return historyParts?[id]
  }
  func inheritedTitle(_ id:UUID) -> String? {
    part(id)?.inherited(recordingNames,aliases:radio?.names ?? [:])
  }
  func partTitle(_ id:UUID, _ title:String) -> String {
    let saved = recordingNames.savedPart(id)
    if saved > 0 {
      let base = recordingNames.name(id) ?? inheritedTitle(id) ?? title
      return "Part \(saved) · " + base
    }
    return part(id)?.title(id,recordingNames,aliases:radio?.names ?? [:],fallback:title) ?? title
  }
  private var historyOrder:(UUID,[SessionHeader])?
  private var historyIDs:Set<UUID>?
  var recordingIDs:Set<UUID> {
    if let historyIDs { return historyIDs }
    let ids = Set(history.lazy.map(\.id))
    historyIDs = ids
    return ids
  }
  func activeFirst(_ id:UUID?) -> [SessionHeader] {
    guard let id, history.first?.id != id else { return history }
    if let cached = historyOrder, cached.0 == id { return cached.1 }
    guard let index = history.firstIndex(where:{ $0.id == id }) else { return history }
    var result = history
    let active = result.remove(at:index)
    result.insert(active,at:0)
    historyOrder = (id,result)
    return result
  }
  @Published var favorites = Set(UserDefaults.standard.stringArray(forKey:"library.stars") ?? []) {
    didSet { libraryResults.invalidate(); UserDefaults.standard.set(Array(favorites),forKey:"library.stars") }
  }
  func toggleFavorite(_ id:UUID) {
    if !favorites.insert(id.uuidString).inserted { favorites.remove(id.uuidString) }
  }
  let sync = MacSync()
  @Published var revealSync = false
  func showSyncSettings() {
    UserDefaults.standard.set(true, forKey: "nas.expanded")
    UserDefaults.standard.set(true,forKey:"settings.Recording sync")
    page = .details
    revealSync = true
  }
  weak var radio:Radio?
  let recordingNames = RecordingNames(defaults:.standard)
  func renameRecording(_ id:UUID, to draft:String) {
    objectWillChange.send()
    libraryResults.invalidate()
    recordingNames.set(draft,for:id)
    sync.renamed(id)
  }
  @Published var issue: String?
  private var ticker: Timer?
  private var tick = 0
  @Published private(set) var ready = false
  private var preparing = false
  let store = SessionStore(root:URL.applicationSupportDirectory.appending(path:"Current"))
  let io = DispatchQueue(label:"app.cuktech.recordings",qos:.utility)
  private var pending:UUID?
  init() {
    if let data = UserDefaults.standard.data(forKey: "preset") {
      profile = try? JSONDecoder().decode(Controls.self, from: data)
    }
  }

  func prepare(_ completion:@escaping ()->Void) {
    guard !preparing, !ready else { return }
    preparing = true
    io.async {
      do {
        let headers = try self.store.prepare()
        self.previews.prune(keeping:headers)
        DispatchQueue.main.async {
          self.history = headers
          // Include offscreen recordings in search. Yield the storage queue between files.
          Task { @MainActor in
            for entry in headers where entry.needsRefresh {
              await self.refreshPreview(entry)
            }
          }
          self.ready = true
          completion()
          let defaults=UserDefaults.standard
          let saved=defaults.stringArray(forKey:"graph.restore") ?? []
          defaults.removeObject(forKey:"graph.restore")
          if defaults.bool(forKey:"NSQuitAlwaysKeepsWindows") {
            for entry in headers where saved.contains(entry.id.uuidString) {
              let name=self.recordingNames.name(entry.id) ?? entry.displayTitle(self.radio?.names ?? [:])
              self.showGraph(entry.id,title:name,timestamp:entry.timestamp)
            }
          }
        }
      } catch {
        DispatchQueue.main.async {
          self.preparing = false
          self.issue = "Unable to open recordings. " + error.localizedDescription
        }
      }
    }
  }
  // Only requested after the cable has authenticated.
  func recovery() -> [Session] {
    let marker = UserDefaults.standard.stringArray(forKey:"unfinishedRecording.v1") ?? []
    return io.sync { marker.dropFirst().compactMap { UUID(uuidString:$0) }.compactMap { try? store.load($0) } }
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
  private func publish(_ header:SessionHeader) {
    history.removeAll { $0.id == header.id }
    history.insert(header,at:history.firstIndex { SessionHeader.before(header,$0) } ?? history.endIndex)
    sync.changed()
  }

  func periodic(_ value:Session,completion:@escaping (Bool)->Void) {
    let token = UUID()
    pending = token
    io.async {
      let result = Result { try self.store.save(value) }
      DispatchQueue.main.async {
        guard self.pending == token else { return }
        self.pending = nil
        completion(self.accept(result))
      }
    }
  }
  private func accept(_ result:Result<SessionHeader,Error>) -> Bool {
    do { publish(try result.get()); return true }
    catch { issue = error.localizedDescription; return false }
  }
  // Reset, rollover and disconnect must wait for durable storage.
  func saveLive(_ segment: Session) -> Bool {
    guard ready, !segment.samples.isEmpty || !segment.signals.isEmpty else { return false }
    pending = nil
    return accept(io.sync { Result { try store.save(segment) } })
  }
  func saveSession() {
    guard demo, !session.samples.isEmpty else { return }
    if saveLive(session) { session = Session() }
  }
  @Published private(set) var merging = false
  func merge(_ ids:Set<UUID>, removeGaps:Bool = false, completion:@escaping ()->Void) {
    guard !merging,!sync.busy,ids.count>=2 else { return }
    merging = true
    io.async {
      let result = Result { () -> SessionHeader in
        var count = 0
        let parts = try ids.map { id in
          let part = try self.store.load(id)
          count += part.samples.count + part.signals.count
          guard count <= 100_000 else { throw MergeError.limit }
          return part
        }
        return try self.store.save(Session.merge(parts, removeGaps:removeGaps))
      }
      DispatchQueue.main.async {
        self.merging = false
        if self.accept(result) { completion() }
      }
    }
  }
  func remove(_ ids:Set<UUID>) {
    guard !merging,!sync.busy else { return }
    merging = true
    let ledger=sync.enabled ? sync.ledger:nil
    io.async {
      var removed = Set<UUID>()
      for id in ids {
        do {
          let key="delete."+id.uuidString.lowercased()
          ledger?.save(key,"pending")
          do {try self.store.delete(id)} catch { ledger?.save(key); throw error }
          removed.insert(id)
        } catch {
          DispatchQueue.main.async { self.issue = error.localizedDescription }
        }
      }
      let deleted = removed
      DispatchQueue.main.async {
        let titles = SessionHeader.retainedTitles(self.history, removing:deleted,
          aliases:self.radio?.names ?? [:], name:self.recordingNames.name)
        for (id,title) in titles {
          self.recordingNames.set(title,for:id)
          ledger?.retainTitle(id.uuidString.lowercased())
        }
        for (id,number) in SessionHeader.gapNumbers(self.history,removing:deleted) {
          self.recordingNames.savePart(number,for:id)
        }
        for id in deleted {
          self.recordingNames.set("",for:id)
          self.recordingNames.savePart(0,for:id)
        }
        self.history.removeAll { deleted.contains($0.id) }
        self.merging=false
        self.sync.changed()
      }
    }
  }
  let previews = PreviewCache(directory:URL.cachesDirectory.appending(path:"Cuktech/RecordingPreviews"))
  @Published var cacheStatus = ""
  func clearPreviews() {
    cacheStatus = "Clearing…"
    io.async { [previews] in
      let result = Result { try previews.clear() }
      DispatchQueue.main.async {
        do {
          try result.get()
          self.cacheStatus = "Cache cleared"
        } catch { self.cacheStatus = "Couldn’t clear cache" }
      }
    }
  }

  @MainActor func refreshPreview(_ entry: SessionHeader) async {
    guard entry.needsRefresh, !Task.isCancelled else { return }
    let updated: SessionHeader? = await withCheckedContinuation { continuation in
      io.async { [store, previews] in
        continuation.resume(returning:try? previews.refreshed(entry) { try store.load(entry.id) })
      }
    }
    guard let updated, !updated.needsRefresh,
          let index = history.firstIndex(where:{ $0.id == entry.id && $0.revision == entry.revision })
    else { return }
    history[index] = updated
  }

  func load(_ id:UUID) async throws -> Session {
    try await withCheckedThrowingContinuation { continuation in
      io.async { [store] in continuation.resume(with:Result { try store.load(id) }) }
    }
  }
  func openCurrent(_ recording:Session) {
    let entry = SessionHeader(recording,bytes:0)
    showGraph(entry.id,title:recordingNames.name(entry.id) ?? entry.displayTitle(radio?.names ?? [:]),timestamp:entry.timestamp)
  }

  private func display(_ recording:Session, ticket:UInt, title:String, timestamp:String, following:Bool) {
    let resolved = history.first(where: { $0.id == recording.id }).map {
      recordingNames.name($0.id) ?? $0.displayTitle(radio?.names ?? [:],current:recording)
    } ?? title
    CTShowGraph(ticket,partTitle(recording.id,resolved),timestamp,following,recording.samples.count,{ index, values in
      recording.graphRow(index,values)
    },csvWriter(recording,live:recording.isLive == true))
  }

  // The monitor counts the whole run, including sealed segments. Resolve the
  // requested ordinal in order without combining or rewriting any files.
  @MainActor func inspectExclusion(_ session:Session, monitor:Bool, index:Int) {
    let current = radio?.currentRecording
    let previous = monitor ? (radio?.segments ?? []).filter { $0 != current?.id } : []
    Task { @MainActor in
      do {
        var remaining = index
        func open(_ part:Session) -> Bool {
          let count = part.gaps - part.shortGaps
          guard remaining < count else { remaining -= count; return false }
          let entry = SessionHeader(part,bytes:0)
          let name = recordingNames.name(part.id) ?? entry.displayTitle(radio?.names ?? [:])
          showGraph(part.id,title:name,timestamp:entry.timestamp,gap:remaining + 1)
          return true
        }
        if !monitor { _ = open(session); return }
        for id in previous {
          let part = try await load(id)
          if open(part) { return }
        }
        if let current, open(current) { return }
        // Waiting and uncommitted idle-tail readings may only exist in memory.
        var snapshot = Session()
        snapshot.isLive = true
        for sample in session.samples { snapshot.add(sample) }
        let local = index - (session.gaps - session.shortGaps - (snapshot.gaps - snapshot.shortGaps))
        guard local >= 0, local < snapshot.gaps - snapshot.shortGaps else {
          issue = "This interval is outside the available live readings."
          return
        }
        let ticket = CTBeginGraphAtGap("snapshot:" + snapshot.id.uuidString,local + 1)
        if ticket != 0 {
          display(snapshot,ticket:ticket,title:"Monitor snapshot",timestamp:SessionHeader(snapshot,bytes:0).timestamp,following:false)
        }
      } catch { issue = error.localizedDescription }
    }
  }

  func showGraph(_ id:UUID, title:String, timestamp:String, gap:Int = 0) {
    let ticket = CTBeginGraphAtGap(id.uuidString,gap)
    guard ticket != 0 else { return }
    Task { @MainActor in
      var count = 0
      while CTGraphOpen(ticket), let current = radio?.currentRecording, current.id == id {
        if current.samples.count != count {
          count = current.samples.count
          display(current,ticket:ticket,title:title,timestamp:timestamp,following:true)
        }
        try? await Task.sleep(for:.seconds(1))
      }
      guard CTGraphOpen(ticket) else { return }
      // A finished or rolled-over segment stays attached to its original UUID.
      do {
        let recording = try await load(id)
        display(recording,ticket:ticket,title:title,timestamp:timestamp,following:false)
      } catch {
        if count == 0 { CTCancelGraph(ticket) }
        else { CTStopFollowing(ticket) }
        issue = error.localizedDescription
      }
    }
  }
  private func csvWriter(_ recording: Session,live: Bool) -> CTExport {
    { url, progress in
      do { try recording.writeCSV(to:url,live:live,progress:progress) }
      catch is CancellationError { return }
      catch { DispatchQueue.main.async { self.issue = error.localizedDescription } }
    }
  }
  func export(_ s: Session, live: Bool = false) {
    let panel = NSSavePanel()
    panel.allowedContentTypes = [.commaSeparatedText]
    panel.nameFieldStringValue = live ? "Cuktech-Power.csv" : "Cuktech-Demo.csv"
    if panel.runModal() == .OK, let url = panel.url {
      CTWriteCSV(url,csvWriter(s,live:live))
    }
  }
}
