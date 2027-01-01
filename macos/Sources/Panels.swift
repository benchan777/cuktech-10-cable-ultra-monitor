import AppKit
import UniformTypeIdentifiers
import SwiftUI
import UserNotifications

struct ControlsPanel: View {
  @EnvironmentObject var radio: Radio
  @EnvironmentObject var studio: Studio
  @State private var reset = false
  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      if !studio.demo && radio.authorized {
        LiveControls().environmentObject(radio)
      } else if !studio.demo {
        ContentUnavailableView(
          "Settings unavailable", systemImage: "lock",
          description: Text(
            "Reading and applying settings requires an authenticated Xiaomi session. Preview the controls in Demo."
          ))
        Text(
          "OUT1 & OUT2  •  Safe charging, UFCS\nOUT2  •  SCP\nDisplay  •  Brightness, screen lock, page and rotation interval"
        ).lineSpacing(9).card()
      } else {
        LiveControls()
        Text("OUT1 supports data transfer up to 480 Mbps. Turning off UFCS may favor faster PPS on compatible phones. Xiaomi also recommends disabling SCP on some Honor phones to prioritize PPS.")
          .foregroundStyle(TileInk.secondary)
        HStack {
          Button(studio.profile == nil ? "Save preset" : "Update preset") { studio.saveProfile() }
          Button("Apply preset") { if let p = studio.profile { studio.controls = p } }.disabled(
            studio.profile == nil)
          Spacer()
          Button("Reset demo settings", role: .destructive) { reset = true }
        }
        Text("Demo settings are local. The sample power curve follows a fixed pattern.")
          .foregroundStyle(TileInk.secondary)
      }
    }.toggleStyle(.switch)
      .confirmationDialog("Reset simulated controls?", isPresented: $reset) {
        Button("Reset demo", role: .destructive) { studio.controls = Controls() }
      }
  }
}
private struct RecordingSyncButton: View {
  @ObservedObject var sync: MacSync
  @EnvironmentObject private var studio: Studio
  @State private var asking = false
  @State private var code = ""
  @State private var requested = false
  @State private var error = false

  private func start() {
    guard sync.enabled, !sync.busy, !studio.merging else { return }
    requested = true
    sync.run(code:code)
    code = ""
    asking = false
  }

  var body: some View {
    if sync.enabled {
      Button {
        if sync.trusted { start() } else { asking = true }
      } label: {
        HStack(spacing:5) {
          if sync.busy { ProgressView().controlSize(.mini) }
          else { Image(systemName: requested ? "checkmark.icloud" : "arrow.triangle.2.circlepath") }
          Text(sync.busy ? "Syncing" : requested ? "Synced" : "Sync now")
        }.frame(minWidth:78)
      }
      .glassAction()
      .disabled(sync.busy || studio.merging)
      .help(sync.busy ? sync.status : "Sync recordings with your NAS")
      .popover(isPresented:$asking) {
        VStack(alignment:.leading,spacing:12) {
          Text("Sync recordings").font(.headline)
          SecureField("Six-digit verification code",text:$code).textFieldStyle(.roundedBorder)
          HStack {
            Button("Cancel") { asking = false }.keyboardShortcut(.cancelAction)
            Spacer()
            Button("Sync now") { start() }.keyboardShortcut(.defaultAction)
              .disabled(code.range(of:"^[0-9]{6}$",options:.regularExpression) == nil)
          }
        }.padding().frame(width:260).onDisappear { code = "" }
      }
      .task(id:sync.busy) {
        guard requested, !sync.busy else { return }
        if sync.testFailed { requested = false; error = true; return }
        do { try await Task.sleep(for:.seconds(3)) } catch { return }
        requested = false
      }
      .alert("Recording sync failed",isPresented:$error) {
        Button("OK") {}
      } message: { Text(sync.status) }
    }
  }
}

private struct RecordingBadge: View {
  @ObservedObject var sync: MacSync
  let entry: SessionHeader
  let active: Bool
  var body: some View {
    if sync.enabled {
      let badge = sync.badge(entry, active: active)
      let tint: Color = switch badge.1 {
      case "Synced": Ink.efficiency
      case "Sync failed": .orange
      default: .secondary
      }
      Image(systemName:badge.0).frame(width:20,height:16)
        .foregroundStyle(tint)
        .accessibilityLabel(badge.1).help(badge.1)
    }
  }
}

private struct ClearSelectionButton: View {
  let clear: () -> Void
  @State private var hovering = false

  var body: some View {
    Button(action:clear) {
      Image(systemName:"xmark.circle.fill")
        .font(.system(size:16))
        .foregroundStyle(hovering ? Color.primary : Color.secondary)
        .frame(width:24,height:24)
        .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .onHover { hovering = $0 }
    .keyboardShortcut(.cancelAction)
    .accessibilityLabel("Clear selection")
    .help("Clear selection")
  }
}

struct SessionsPanel<Notices: View>: View {
  @ViewBuilder let notices: () -> Notices
  @Environment(\.colorScheme) private var scheme
  @Environment(\.colorSchemeContrast) private var contrast
  @EnvironmentObject var studio: Studio
  @EnvironmentObject var radio: Radio
  @State private var selection = RecordingSelection()
  @State private var pending = Set<UUID>()
  @State private var editor: RecordingEditor?
  private func finishRename() {
    guard let edit = editor else { return }
    editor = nil
    guard studio.recordingIDs.contains(edit.id), let name = edit.change else { return }
    let automatic = studio.inheritedTitle(edit.id) ?? studio.history.first { $0.id == edit.id }?.displayTitle(radio.names,current:radio.currentRecording)
    studio.renameRecording(edit.id,to:name == automatic ? "" : name)
  }
  private func beginRename(_ entry:SessionHeader) {
    guard editor?.id != entry.id, !studio.merging else { return }
    finishRename()
    let title = studio.recordingNames.name(entry.id) ?? studio.inheritedTitle(entry.id) ?? entry.displayTitle(radio.names,current:radio.currentRecording)
    editor = RecordingEditor(entry.id,title)
  }
  @State private var mergeIDs = Set<UUID>()
  @State private var confirmMerge = false
  @State private var removeGaps = false
  @State private var confirming = false
  @State private var query = ""
  @AppStorage("library.order") private var order = "Newest"
  @State private var starred = false
  @State private var pendingOnly = false
  @State private var port = 0
  private var results: RecordingResults.Page {
    let current = radio.activeArchive
    let text = query.trimmingCharacters(in:.whitespacesAndNewlines)
    let unsynced = pendingOnly && studio.sync.enabled
    let protected = studio.protectedIDs
    let matches = radio.currentRecording.map { port == 1 ? $0.oneWh > 0 : $0.twoWh > 0 }
    var key = RecordingResults.Key(query:text,order:order,port:port,starred:starred,
      unsynced:unsynced,active:current,activeMatches:port == 0 ? nil : matches,
      protected:protected,names:text.isEmpty ? [:] : radio.names)
    if !text.isEmpty, let current, let row = studio.history.first(where:{ $0.id == current }) {
      key.activeTitle = row.displayTitle(radio.names,current:radio.currentRecording)
    }
    // A sync can change ledger entries independently of the session headers.
    if unsynced && studio.sync.busy { studio.libraryResults.invalidate() }
    return studio.libraryResults.page(key) {
      if text.isEmpty && !starred && !unsynced && port == 0 && order == "Newest" {
        return studio.activeFirst(current)
      }
      let rows = studio.activeFirst(current).filter { row in
        if starred && !studio.favorites.contains(row.id.uuidString) { return false }
        if unsynced && studio.sync.badge(row,active:protected.contains(row.id)).1 == "Synced" { return false }
        if port != 0 {
          let recorded = port == 1 ? row.oneWh > 0 : row.twoWh > 0
          guard (row.id == current ? matches ?? recorded : recorded) else { return false }
        }
        return text.isEmpty || row.displayTitle(radio.names,current:radio.currentRecording).localizedCaseInsensitiveContains(text)
          || studio.partTitle(row.id,studio.recordingNames.name(row.id) ?? row.displayTitle(radio.names,current:radio.currentRecording)).localizedCaseInsensitiveContains(text)
          || row.devices.contains { $0.localizedCaseInsensitiveContains(text) }
          || row.timestamp.localizedCaseInsensitiveContains(text)
      }
      if order == "Newest" { return rows }
      return rows.sorted { a,b in
        if a.id==current || b.id==current { return a.id==current && b.id != current }
        if order=="Oldest" { return SessionHeader.before(b,a) }
        if order=="Duration", a.duration != b.duration { return (a.duration ?? -1) > (b.duration ?? -1) }
        if order=="Energy", a.wattHours != b.wattHours { return a.wattHours > b.wattHours }
        return SessionHeader.before(a,b)
      }
    }
  }
  private var eligible:Set<UUID> { studio.recordingIDs.subtracting(studio.protectedIDs) }
  private var filters:some View {
    HStack(spacing:6) {
      TextField("Search recordings",text:$query,prompt:Text("Search").foregroundStyle(TileInk.secondary))
        .recordingField(search:true)
        .onExitCommand { query = "" }
        .accessibilityLabel("Search recordings").help("Search by device, name or date. Escape clears the search.")
        .frame(minWidth:90,maxWidth:210)
      Button { starred.toggle() } label: { Image(systemName:starred ? "star.fill":"star") }.help("Favourites only").accessibilityLabel("Favourites only")
        .accessibilityValue(starred ? "On" : "Off")
      RecordingFilters(order:$order, port:$port, pendingOnly:$pendingOnly, syncEnabled:studio.sync.enabled) {
        starred=false; pendingOnly=false; port=0; query=""
      }.fixedSize()
    }
  }
  private func request(_ ids:Set<UUID>) {
    pending = ids.intersection(eligible)
    confirming = !pending.isEmpty
  }
  private func actions(total:Int,allowed:Set<UUID>, checked:Set<UUID>) -> some View {
    let bulk = RecordingSelection.bulkActions(selected:checked.count, eligible:allowed.count)
    return HStack(spacing:12) {
      if bulk.deselectAll {
        ClearSelectionButton { selection.replace(with:[]) }
      }
      Text(recordingCountLabel(total:total, selected:checked.count))
        .font(.headline).monospacedDigit().lineLimit(1).minimumScaleFactor(0.85)
      if checked.isEmpty { filters }
      Spacer()
      RecordingSyncButton(sync:studio.sync)
      Button("Open CSV…") { CTOpenGraph() }.glassAction()
      if bulk.selectAll {
        Button("Select All") { selection.replace(with:allowed) }
      }
      if !checked.isEmpty {
        if checked.count == 1 {
          Button { if let entry = studio.history.first(where:{ checked.contains($0.id) }) { beginRename(entry) } } label: { Image(systemName:"pencil") }
            .keyboardShortcut("r",modifiers:.command).help("Rename selected recording (⌘R)")
            .accessibilityLabel("Rename selected recording")
        } else {
          Button {
            mergeIDs = checked
            removeGaps = false
            confirmMerge = true
          } label: {
            Label(studio.merging ? "Merging…" : "Merge",systemImage:"arrow.triangle.merge")
          }.keyboardShortcut("m",modifiers:[.command,.shift]).disabled(studio.sync.busy)
        }
        Button(role:.destructive) { request(checked) } label: {
          Label("Delete Selected",systemImage:"trash")
        }.keyboardShortcut(.delete,modifiers:.command).disabled(studio.sync.busy)
      }
    }.frame(minHeight:25).padding(12).background(TileInk.header,in:RoundedRectangle(cornerRadius:16))
      .sheet(isPresented:$confirmMerge) {
        VStack(alignment:.leading,spacing:16) {
          Text("Merge \(mergeIDs.count) recordings?").font(.title2.bold())
          Text("Create a new recording in time order. Originals stay saved. Gaps never add energy.")
          Toggle("Remove gaps",isOn:$removeGaps)
            .toggleStyle(.checkbox)
          Text("Skip time between recordings. Keep pauses within each recording.")
            .font(.callout).foregroundStyle(.secondary)
          HStack {
            Spacer()
            Button("Cancel",role:.cancel) { confirmMerge = false }.keyboardShortcut(.cancelAction)
            Button("Merge") {
              let ids = mergeIDs
              confirmMerge = false
              guard !studio.sync.busy else { studio.issue = "Wait for sync to finish before merging."; return }
              guard ids.isSubset(of:eligible) else { studio.issue = "Select completed sessions only."; return }
              studio.merge(ids,removeGaps:removeGaps) { selection.retain(eligible.subtracting(ids)) }
            }.keyboardShortcut(.defaultAction).buttonStyle(.glassProminent)
          }
        }.padding(24).frame(width:420)
      }
  }

  @ViewBuilder private func recordings(rows:[SessionHeader],allowed:Set<UUID>, checked:Set<UUID>) -> some View {
    if studio.history.isEmpty {
      ContentUnavailableView {
        Label("No saved sessions",systemImage:"clock.arrow.circlepath")
      } description: { Text("Cable recordings save automatically.") }
        actions: {
          HStack {
            RecordingSyncButton(sync:studio.sync)
            Button("Open CSV…") { CTOpenGraph() }.glassAction()
          }
        }
    } else {
      LazyVStack(spacing:12) {
        if rows.isEmpty { ContentUnavailableView.search(text:query) }
        ForEach(rows) { entry in
          HistoryRow(entry:entry,active:!allowed.contains(entry.id),selected:Binding(
            get:{ selection.ids.contains(entry.id) },
            set:{ on in
              guard allowed.contains(entry.id) else { return }
              if NSEvent.modifierFlags.contains(.shift) {
                selection.extend(to:entry.id, ordered:rows.map(\.id).filter(allowed.contains))
              } else {
                selection.set(entry.id, selected:on)
              }
            }),remove:{ request([entry.id]) },contextDelete:{ request(checked.contains(entry.id) ? checked : [entry.id]) },
            merge: { mergeIDs = checked; removeGaps = false; confirmMerge = true },
            canMerge: checked.contains(entry.id) && checked.count > 1,
            editor: editor?.id == entry.id ? editor : nil,
            rename:{ beginRename(entry) }, save:finishRename, cancel:{ editor = nil })
        }
      }.disabled(studio.merging)
    }
  }

  @ViewBuilder private var headerEdge: some View {
    if !studio.history.isEmpty {
      VStack(spacing:0) {
        Divider().overlay(Color.primary.opacity(contrast == .increased ? 0.32 : 0.06))
        LinearGradient(colors:[Color.black.opacity(scheme == .dark ? 0.22 : 0.08), .clear],
                       startPoint:.top,endPoint:.bottom).frame(height:6)
      }.allowsHitTesting(false).accessibilityHidden(true)
    }
  }

  var body: some View {
    let page = results
    let rows = page.rows
    let allowed = page.allowed
    let checked = selection.ids.intersection(allowed)
    let locked = studio.merging
    let surface = scheme == .dark ? Midnight.window : Color(nsColor:.windowBackgroundColor)
    VStack(spacing:0) {
      // Keep the controls outside the scrolling viewport, including during elastic overscroll.
      if !studio.history.isEmpty {
        actions(total:rows.count,allowed:allowed, checked:checked)
          .disabled(locked)
          .padding(.horizontal,PageLayout.margin).padding(.top,10).padding(.bottom,8)
          .background(surface.ignoresSafeArea(edges:.top))
      }
      ScrollViewReader { proxy in
        ScrollView {
          VStack(alignment:.leading,spacing:PageLayout.cardSpacing) {
            notices()
            recordings(rows:rows,allowed:allowed, checked:checked)
          }.padding(.horizontal,PageLayout.margin).padding(.top,8).padding(.bottom,20)
        }
        .onChange(of:editor?.id) { _, id in
          if let id { proxy.scrollTo(id) }
        }
        .overlayPreferenceValue(RecordingHitRegions.self) { regions in
          if !locked {
            GeometryReader { geo in
              RecordingClicks(
                editor:regions.first(where:{ $0.editor }).map { geo[$0.bounds] },
                commit:finishRename,
                targets:regions.compactMap { region in
                  region.toggle.map { (geo[region.bounds], $0) }
                },
                controls:regions.filter { $0.toggle == nil }.map { region in
                  let rect = geo[region.bounds]
                  return rect.union(rect.offsetBy(dx:-region.leading,dy:0))
                }
              ).frame(width:geo.size.width,height:geo.size.height).allowsHitTesting(false)
            }
          }
        }
        .scrollEdgeEffectHidden(true,for:.top)
        .clipped()
        .overlay(alignment:.top) {
          headerEdge
        }
      }
    }
    .onChange(of:allowed) { _, ids in selection.retain(ids) }
    .onChange(of:studio.recordingIDs) { _, ids in
      if let editor, !ids.contains(editor.id) { self.editor = nil }
    }
    .onDisappear { finishRename() }
    .confirmationDialog("Delete \(pending.count) saved \(pending.count == 1 ? "session" : "sessions")?",isPresented:$confirming,titleVisibility:.visible) {
      Button("Delete",role:.destructive) {
        guard !studio.sync.busy else { studio.issue = "Wait for sync to finish before deleting."; return }
        let deleting = pending.intersection(eligible)
        if !deleting.isEmpty {
          studio.remove(deleting)
          selection.retain(eligible.subtracting(deleting))
        }
      }
      Button("Cancel",role:.cancel) {}
    } message: { Text(studio.sync.enabled ? "Deleting also removes these recordings from the NAS and other synced devices on their next sync." : "This permanently removes the selected recordings from this Mac.") }
  }
}

// Resolve the visible cards and their controls in a single viewport coordinate
// space. AppKit already counts clicks, so no child has to wait for a second one.
private struct RecordingHitRegions: PreferenceKey {
  struct Region {
    let bounds: Anchor<CGRect>
    let toggle: (() -> Void)?
    var leading:CGFloat = 0
    var editor = false
  }
  static var defaultValue: [Region] { [] }
  static func reduce(value: inout [Region], nextValue: () -> [Region]) {
    value.append(contentsOf: nextValue())
  }
}

extension View {
  func recordingControl(when visible:Bool = true, leading:CGFloat = 0) -> some View {
    anchorPreference(key:RecordingHitRegions.self, value:.bounds) {
      visible ? [.init(bounds:$0, toggle:nil, leading:leading)] : []
    }
  }
}

private struct RecordingClicks: NSViewRepresentable {
  let editor: CGRect?
  let commit: () -> Void
  let targets: [(CGRect, () -> Void)]
  let controls: [CGRect]

  final class Surface: NSView {
    override var isFlipped: Bool { true }
    override func hitTest(_ point:NSPoint) -> NSView? { nil }
    var clicks: RecordingClicks?
    var monitor: Any?
    func attach() {
      monitor = NSEvent.addLocalMonitorForEvents(matching:.leftMouseDown) { [weak self] event in
        guard let self, let window = self.window, event.window === window,
              window.attachedSheet == nil, !self.isHiddenOrHasHiddenAncestor,
              let clicks = self.clicks else { return event }
        let point = self.convert(event.locationInWindow,from:nil)
        if let editor = clicks.editor, !editor.contains(point) { clicks.commit() }
        guard self.visibleRect.contains(point),
              RecordingClick.accepts(point, count:event.clickCount,
                modified: !event.modifierFlags.intersection([.shift,.command,.control,.option]).isEmpty,
                controls:clicks.controls),
              let target = clicks.targets.first(where:{ $0.0.contains(point) }) else { return event }
        target.1()
        return nil
      }
    }
  }
  func makeNSView(context:Context) -> Surface {
    let view = Surface()
    view.attach()
    return view
  }
  func updateNSView(_ view:Surface, context:Context) { view.clicks = self }
  static func dismantleNSView(_ view:Surface, coordinator:()) {
    if let monitor = view.monitor { NSEvent.removeMonitor(monitor) }
    view.monitor = nil
    view.clicks = nil
  }
}

private struct RecordingCopyActions: View {
  @ObservedObject var sync: MacSync
  let entry: SessionHeader

  private var filename: String? {
    sync.enabled ? sync.ledger.syncedFilename(entry) : nil
  }

  private func copy(_ text: String) {
    NSPasteboard.general.clearContents()
    NSPasteboard.general.setString(text, forType: .string)
  }

  var body: some View {
    Button("Copy Recording ID") { copy(entry.id.uuidString.lowercased()) }
    Button("Copy Synology Filename") {
      if let filename { copy(filename) }
    }
    .disabled(filename == nil)
  }
}

struct HistoryRow: View {
  @EnvironmentObject var studio: Studio
  @EnvironmentObject var radio: Radio
  @State private var detail:Session?
  @State private var livePreview:[Sample]?
  @State private var naming: Accessory?
  @State private var deviceDraft = ""
  private func editDevice(_ device: Accessory) {
    if let editor, editor.change == nil { cancel() }
    deviceDraft = radio.names[device.code] ?? device.name
    naming = device
  }
  @State private var hovering = false
  private var current:Session? { radio.currentRecording.flatMap { $0.id == entry.id ? $0 : nil } }
  let entry:SessionHeader
  let active:Bool
  @Binding var selected:Bool
  let remove:()->Void
  let contextDelete:()->Void
  let merge:()->Void
  let canMerge:Bool
  @State private var loadedDuration: Double?
  @State private var expanded = false
  let editor: RecordingEditor?
  let rename: () -> Void
  let save: () -> Void
  let cancel: () -> Void
  private var rangeClick: some Gesture {
    TapGesture().modifiers(.shift).onEnded { if !active { selected.toggle() } }
  }
  private let outputGap: CGFloat = 16
  private let headerGap: CGFloat = 10

  // Center the trailing controls against all three summary lines, even while details are open.
  private func summary(_ title:String, tooltip:String, outputWidth:CGFloat, previewWidth:CGFloat) -> some View {
    let disclosureWidth: CGFloat = 12
    let sampleWidth: CGFloat = 132
    let previous = current == nil && radio.segments.contains(entry.id) && entry.id != radio.activeArchive
    let lockHelp = previous
      ? "This segment belongs to an ongoing recording. It will unlock automatically when the session ends."
      : (current == nil ? "This recording is protected for recovery." : "This recording is still in progress.")
    let titleHeight: CGFloat = 22
    // Both lines use the same leading edge, including in the compact layout.
    let sampleStart = disclosureWidth + 2 * (outputWidth + outputGap)
    return HStack(alignment:.center,spacing:headerGap) {
      VStack(alignment:.leading,spacing:6) {
        HStack(alignment:.top,spacing:headerGap) {
          HStack(spacing:headerGap) {
            Toggle("Select " + title,isOn:$selected).toggleStyle(.checkbox).labelsHidden()
              .accessibilityLabel("Select " + title)
              .help("Shift-click to select a range of completed recordings")
              .recordingControl(when:!active)
              .opacity(active ? 0 : 1).disabled(active).allowsHitTesting(!active).accessibilityHidden(active)
              .overlay {
                if active {
                  Image(systemName:"lock.fill").foregroundStyle(Ink.efficiency)
                    .accessibilityLabel("Recording locked").help(lockHelp)
                }
              }
            VStack(alignment:.leading,spacing:2) {
              HStack(spacing:5) {
                RecordingBadge(sync:studio.sync,entry:entry,active:active)
                if studio.favorites.contains(entry.id.uuidString) { Image(systemName:"star.fill").foregroundStyle(gold) }
                if let editor {
                  InlineRecordingName(edit:editor,save:save,cancel:cancel,products:entry.products(current:current),editDevice:editDevice)
                } else {
                  Text(title).font(.headline).lineLimit(1).fixedSize(horizontal:false,vertical:true).help(tooltip).simultaneousGesture(rangeClick)
                  Button(action:rename) {
                    Image(systemName:"pencil")
                      .font(.system(size:12,weight:.medium))
                      .foregroundStyle(TileInk.secondary)
                      .frame(width:22,height:titleHeight)
                      .contentShape(Rectangle())
                  }
                  .buttonStyle(.plain).fixedSize()
                  .help("Rename recording").accessibilityLabel("Rename recording").recordingControl()
                  .disabled(studio.merging)
                }
              }.frame(minHeight:titleHeight)
              HStack(spacing:6) {
                Text(entry.timestamp)
                if let length = current?.duration ?? entry.duration ?? loadedDuration {
                  Text("· " + recordingDuration(length)).monospacedDigit().help("Recording duration")
                }
              }.font(.callout).foregroundStyle(TileInk.secondary)
               .fixedSize(horizontal:false,vertical:true)
               .simultaneousGesture(rangeClick)
               .task(id:entry.revision) {
                  if entry.duration == nil { loadedDuration = try? await studio.load(entry.id).duration }
               }
            }
          }.frame(width:active ? sampleStart - headerGap : nil,alignment:.leading)
          if active {
            RecordingIndicator(status:current == nil ? (previous ? "Previous segment" : "Protected") : radio.activityLabel,active:current != nil)
              .frame(width:sampleWidth,height:titleHeight,alignment:.leading)
              .help(lockHelp).accessibilityHint(lockHelp)
          }
        }
        HStack(spacing:0) {
          Button { expanded.toggle() } label: {
            Image(systemName:expanded ? "chevron.down" : "chevron.right")
              .font(.caption.bold()).frame(width:disclosureWidth,height:22,alignment:.leading)
              .contentShape(Rectangle())
          }.buttonStyle(.plain).recordingControl()
            .accessibilityLabel(expanded ? "Collapse recording" : "Expand recording")
            .accessibilityValue(expanded ? "Expanded" : "Collapsed")
          HStack(spacing:outputGap) {
            Text("OUT1   " + number(current?.oneWh ?? entry.oneWh,3) + " Wh").foregroundStyle(aqua).readingColumn(outputWidth,alignment:.leading)
            Text("OUT2   " + number(current?.twoWh ?? entry.twoWh,3) + " Wh").foregroundStyle(gold).readingColumn(outputWidth,alignment:.leading)
            Text("\(current?.samples.count ?? entry.count) samples").foregroundStyle(TileInk.secondary)
              .readingColumn(sampleWidth,alignment:.leading)
          }.monospacedDigit().frame(minHeight:22).contentShape(Rectangle())
            .simultaneousGesture(rangeClick)
        }
      }.frame(width:sampleStart + sampleWidth,alignment:.leading)
        .frame(maxWidth:.infinity,alignment:.leading)
      let preview = current == nil ? entry.preview : livePreview ?? entry.preview
      let interrupted = preview.contains { $0.interrupted == true }
      Button {
        if NSEvent.modifierFlags.contains(.shift) { if !active { selected.toggle() } }
        else { studio.showGraph(entry.id,title:title,timestamp:entry.timestamp) }
      } label: {
        Sparkline(samples:preview)
          .frame(width:previewWidth,height:34).contentShape(Rectangle())
          .background(aqua.opacity(hovering ? 0.12 : 0),in:RoundedRectangle(cornerRadius:6))
      }.buttonStyle(.plain).recordingControl().disabled(entry.count==0)
        .help(interrupted ? "This recording has interruptions. Shading marks gaps between preview segments. Click to open the graph." : "Open recording graph")
        .accessibilityLabel("Open graph for " + title + (interrupted ? ", contains interruptions" : ""))
        .onHover { inside in
          hovering=inside
          if inside { NSCursor.pointingHand.set() } else { NSCursor.arrow.set() }
        }

      VStack(alignment:.trailing,spacing:2) {
        Text("Combined").font(.caption).foregroundStyle(TileInk.secondary)
        Text(number(current?.wattHours ?? entry.wattHours,3) + " Wh").font(.headline).monospacedDigit().foregroundStyle(Ink.output)
      }.frame(width:104,alignment:.trailing).accessibilityElement(children:.combine)
        .simultaneousGesture(rangeClick)
      Button {
        studio.showGraph(entry.id,title:title, timestamp:entry.timestamp)
      } label: { Image(systemName:"chart.xyaxis.line") }
        .glassAction().help("View graph").accessibilityLabel("View graph").recordingControl()
        .disabled(entry.count == 0)
      Button("CSV") {
        Task {
          do {
            if let current { studio.export(current,live:true) }
            else { studio.export(try await studio.load(entry.id),live:entry.isLive == true) }
          }
          catch { studio.issue = error.localizedDescription }
        }
      }.accessibilityLabel("Export " + title + " as CSV").help("Export recording as CSV").recordingControl()
      // Keep the native button footprint so ViewThatFits picks the same layout for every row.
      Button(role:.destructive,action:remove) { Image(systemName:"trash") }
        .help("Delete session").recordingControl(when:!active).disabled(active || studio.sync.busy).allowsHitTesting(!active)
        .accessibilityHidden(active).opacity(active ? 0 : 1)
    }
  }

  var body: some View {
    let automatic = studio.inheritedTitle(entry.id) ?? entry.displayTitle(radio.names,current:radio.currentRecording)
    let custom = studio.recordingNames.name(entry.id)
    let title = studio.partTitle(entry.id,custom ?? automatic)
    let tooltip = custom != nil && title != automatic ? title + " · " + automatic : title
    VStack(alignment:.leading,spacing:6) {
      ViewThatFits(in:.horizontal) {
        summary(title,tooltip:tooltip,outputWidth:160,previewWidth:120)
        summary(title,tooltip:tooltip,outputWidth:120,previewWidth:64)
      }
      if expanded {
        VStack(spacing:12) {
          if let detail = current ?? detail {
            if entry.isLive == true { EnergySummary(session:detail) }
            Curve(session:detail,history:true)
          } else { Text("Loading recording…") }
        }.padding(.top,10).task(id:entry.revision) {
          do {
            guard current == nil else { return }
            let loaded = try await studio.load(entry.id)
            if !Task.isCancelled { detail = loaded }
          } catch {
            if !Task.isCancelled { expanded = false; studio.issue = error.localizedDescription }
          }
        }.onDisappear { detail = nil }
      }
    }
    .padding(.bottom,expanded ? 6 : 0)
    .card(tint:expanded ? aqua : .clear,verticalPadding:10)
    .overlay {
      RoundedRectangle(cornerRadius:20,style:.continuous)
        .strokeBorder(selected ? aqua : aqua.opacity(editor != nil ? 0.8 : expanded ? 0.55 : 0),lineWidth:selected ? 2 : 1.5)
        .allowsHitTesting(false)
    }
    .contentShape(.interaction, RoundedRectangle(cornerRadius:20,style:.continuous))
    .task(id:current != nil) {
      while !Task.isCancelled, let value=current {
        livePreview=value.powerPreview()
        try? await Task.sleep(for:.seconds(6))
      }
      if !Task.isCancelled { livePreview=nil }
    }

    .transformAnchorPreference(key:RecordingHitRegions.self,value:.bounds) { regions, bounds in
      regions.append(.init(bounds:bounds,toggle:{ expanded.toggle() }))
    }
    .contextMenu {
      Button(studio.favorites.contains(entry.id.uuidString) ? "Remove Favourite":"Add Favourite") {
        studio.toggleFavorite(entry.id)
      }
      Button("Rename Recording",action:rename).disabled(studio.merging)
      ForEach(entry.products(current:current)) { device in
        Button("Name Device for All Recordings · " + device.code + "…") { editDevice(device) }
      }
      Divider()
      RecordingCopyActions(sync: studio.sync, entry: entry)
      if !active {
        Button("Merge Selected…",action:merge).disabled(!canMerge || studio.sync.busy)
        Divider()
        Button(selected ? "Delete Selected…" : "Delete Recording…",role:.destructive,action:contextDelete).disabled(studio.sync.busy)
      }
    }
    .sheet(item:$naming) { device in
      DeviceNameEditor(device:device,draft:$deviceDraft) {
        naming = nil
      }
    }
    .padding(.bottom,expanded ? 12 : 0) // Add to the list’s 8 pt spacing outside the hit area.
  }
}
// Keep typing local to the field, even when history is reordered or refreshed.
final class RecordingEditor: ObservableObject {
  let id:UUID
  let original:String
  @Published var text:String
  init(_ id:UUID, _ title:String) {
    self.id = id
    original = title
    text = title
  }
  var change:String? { RecordingNames.change(from:original,to:text) }
}

private struct InlineRecordingName:View {
  @ObservedObject var edit:RecordingEditor
  let save:()->Void
  let cancel:()->Void
  let products:[Accessory]
  let editDevice:(Accessory)->Void
  @FocusState private var focused:Bool
  @State private var selection:TextSelection?
  var body:some View {
    HStack(spacing:5) {
      TextField("Recording name",text:$edit.text,selection:$selection,prompt:Text("Automatic title").foregroundStyle(TileInk.secondary))
        .recordingField().focused($focused).accessibilityLabel("Recording name")
        .onSubmit(save).onExitCommand(perform:cancel)
        .help("Clear the name to restore the automatic title.")
        .task(id:edit.id) {
          await Task.yield()
          guard !Task.isCancelled else { return }
          focused = true
          selection = TextSelection(range:edit.text.startIndex..<edit.text.endIndex)
        }
      Button(action:save) { Image(systemName:"checkmark").frame(width:13) }
        .buttonStyle(.borderedProminent).help("Save (Return)").accessibilityLabel("Save name")
      Button(action:cancel) { Image(systemName:"xmark").frame(width:13) }
        .buttonStyle(.bordered).help("Cancel (Escape)").accessibilityLabel("Cancel rename")
      if !products.isEmpty {
        Menu("Device") {
          ForEach(products) { device in
            Button("Name Device for All Recordings · " + device.code + "…") { editDevice(device) }
          }
        }.fixedSize().help("Remember a device name for both outputs")
      }
    }.controlSize(.small).frame(minWidth:140,maxWidth:305).frame(height:22)
      .anchorPreference(key:RecordingHitRegions.self,value:.bounds) {
        [.init(bounds:$0,toggle:nil,editor:true)]
      }
  }
}

// Keep the native switch and its label together for keyboard and VoiceOver users.
struct SettingsSwitchStyle: ToggleStyle {
  func makeBody(configuration: Configuration) -> some View {
    Toggle(isOn: configuration.$isOn) {
      configuration.label.font(.body).frame(maxWidth: .infinity, alignment: .leading)
    }.toggleStyle(.switch).controlSize(.small)
  }
}

private struct SettingsCard<Content:View>:View {
  let title:String
  let icon:String
  let summary:String
  let content:Content
  @Environment(\.settingsSearch) private var search
  @AppStorage private var expanded:Bool
  private var open: Bool { expanded || SettingsQuery(search).active }
  init(title:String,icon:String,summary:String,content:Content) {
    self.title=title
    self.icon=icon
    self.summary=summary
    self.content=content
    _expanded=AppStorage(wrappedValue:true,"settings."+title)
  }
  var body:some View {
    VStack(alignment:.leading,spacing:12) {
      HStack {
        Button { if !SettingsQuery(search).active { expanded.toggle() } } label:{
          HStack {
            Image(systemName:icon).foregroundStyle(aqua).frame(width:18)
            SettingsText(title).font(.headline)
            Spacer()
            if !open { Text(summary).foregroundStyle(TileInk.secondary).lineLimit(1) }
            if title != "Connection" { Image(systemName:open ? "chevron.down":"chevron.right").font(.caption) }
          }.contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityValue(open ? "Expanded":"Collapsed")
          .allowsHitTesting(!SettingsQuery(search).active)
          .accessibilityRespondsToUserInteraction(!SettingsQuery(search).active)
        if title == "Connection" {
          ConnectionDefaults()
          Button { expanded.toggle() } label: {
            Image(systemName:open ? "chevron.down":"chevron.right").font(.caption)
          }.buttonStyle(.plain).accessibilityLabel("Toggle connection settings").disabled(SettingsQuery(search).active)
        }
      }
      if open { Divider(); content }
    }.card()
  }
}

struct PreferencesPanel: View {
  let query: SettingsQuery
  @EnvironmentObject var studio: Studio
  @EnvironmentObject var radio: Radio
  @AppStorage("appearance") private var appearance = "System"
  @AppStorage("prefs.device") private var device = false
  @AppStorage("prefs.key") private var keyOpen = false
  @State private var logs = false
  @State private var confirmForget = false
  private func summary(_ title:String) -> String {
    switch title {
    case "Recording activity":
      let policy=IdlePolicy.read(.standard)
      return policy.enabled ? number(policy.threshold,2)+" W · "+recordingDuration(policy.timeout)+" idle" : "Idle detection off"
    case "Recording sync":
      let sync=studio.sync
      if sync.needsSignIn { return "Sign in again" }
      if sync.busy { return "Working…" }
      return sync.enabled ? (sync.automatic ? "Automatic":"Manual") : "Off"
    case "Appearance": return appearance
    case "Storage": return "Recording previews"
    case "Connection": return radio.retry ? "Automatic reconnect":"Manual reconnect"
    case "Device": return "C2C615U · " + radio.status
    case "About": return "0.26.57"
    default: return "Connection log and checks"
    }
  }
  @ViewBuilder private func section<Content:View>(_ title:String,_ icon:String,@ViewBuilder content:()->Content) -> some View {
    if query.matches(title) { SettingsCard(title:title,icon:icon,summary:summary(title),content:content()) }
  }
  var body: some View {
    VStack(alignment:.leading,spacing:PageLayout.cardSpacing) {
      if !SettingsQuery.sections.keys.contains(where:query.matches) {
        ContentUnavailableView("No matching settings", systemImage:"magnifyingglass",description:Text("Try another term or clear the search."))
      }
      section("Recording activity","waveform") { IdleSettings() }
      section("Recording sync","externaldrive.connected.to.line.below") { SyncPanel(model:studio.sync) }.id("nas.settings")
      section("Appearance","display") {
        HStack(spacing:16) {
          SettingTitle("Theme", "Contrast, transparency and motion follow macOS.")
          Spacer()
          Picker("Theme",selection:$appearance) {
            ForEach(["System","Light","Dark"],id:\.self) { mode in Text(mode).tag(mode) }
          }.pickerStyle(.segmented).labelsHidden().fixedSize()
        }
      }
      section("Storage","internaldrive") {
        StorageSettings()
      }
      section("Connection","antenna.radiowaves.left.and.right") {
        Toggle(isOn: $radio.autoLaunch) { SettingsText("Connect to the saved cable on launch") }
        Divider()
        Toggle(isOn: $radio.retry) { SettingsText("Automatically reconnect") }
        Divider()
        Toggle(isOn: $radio.alerts) { SettingsText("Notify on unexpected disconnect") }
          .onChange(of: radio.alerts) { _, enabled in
            if enabled {
              UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) {
                success, _ in
                if !success {
                  DispatchQueue.main.async {
                    radio.alerts = false
                    radio.record("Notifications unavailable")
                  }
                }
              }
            }
          }

      }.toggleStyle(SettingsSwitchStyle())
      devicePanel
      section("Diagnostics","wrench.and.screwdriver") {
        DisclosureGroup("Connection log and checks",isExpanded:$logs) {
          if logs { diagnosticsBody.padding(.top,10) }
        }
      }
      section("About","info.circle") {
        LabeledContent("Cuktech for macOS",value:"0.26.57")
        Text("CUKTECH 10 Cable Ultra · C2C615U").foregroundStyle(TileInk.secondary)
        #if DEBUG
        if studio.demo { Button("Exit demo") { studio.stopDemo() } }
        else {
          Button("Start demo") { radio.stop(); studio.startDemo(); studio.page = .monitor }
            .disabled(radio.selected != nil)
        }
        #endif
      }
    }.frame(maxWidth:.infinity)
  }
  private var devicePanel:some View {
    section("Device","cable.connector") {
      DisclosureGroup(isExpanded:$device) {
        VStack(alignment:.leading,spacing:10) {
        LabeledContent("Connection", value: radio.status)
        ForEach(0..<2,id: \.self) { index in
          LabeledContent("OUT" + String(index+1) + " USB ID", value: radio.usb[index] ?? "Unavailable")
            .monospacedDigit()
        }
        if let b = radio.selected?.beacon {
          LabeledContent("Product", value: "C2C615U · \(b.product)")
          LabeledContent(
            "MiBeacon",
            value: "v\(b.version) · \(b.auth) · " + (b.registered ? "Registered" : "Unregistered"))
        }
        }.frame(maxWidth:.infinity,alignment:.leading).padding(.top,8)
      } label: { LabeledContent("Cable information",value:"C2C615U") }
      Divider()
      HStack {
        LabeledContent("Firmware",value:radio.firmware)
      }
      Divider()
      DisclosureGroup(isExpanded:$keyOpen) {
        if radio.hasKey {
          Button("Forget saved key",role:.destructive) { confirmForget = true }
            .disabled(radio.busy)
            .confirmationDialog("Forget this cable’s saved key?",isPresented:$confirmForget) {
              Button("Forget saved key",role:.destructive) { radio.forget() }
            } message: { Text("You’ll need the device token to authenticate again.") }
        }

        else { Text(radio.connected ? "No saved key for this cable." : "Connect a cable to manage its key.").foregroundStyle(TileInk.secondary) }
      } label: {
        LabeledContent("Saved key",value:radio.hasKey ? "In Keychain" : radio.connected ? "Not saved" : "—")
      }
    }
  }
  private var diagnosticsBody:some View {
    VStack(alignment:.leading,spacing:12) {
      HStack {
        Text(radio.status).font(.headline)
        Spacer()
        Button("Copy report") {
          NSPasteboard.general.clearContents()
          NSPasteboard.general.setString(radio.report, forType: .string)
        }
      }
      VStack(alignment: .leading, spacing: 12) {
        HStack {
          Text("Connection log · 600 recent events").font(.headline)
          Spacer()
          Button("Clear log") { radio.log = []; radio.packetStats = [:] }
        }
        ScrollView {
          Text(radio.log.isEmpty ? "No events" : radio.log.reversed().joined(separator: "\n")).font(
            .system(.callout, design: .monospaced)
          ).textSelection(.enabled).frame(maxWidth:.infinity,alignment:.leading)
        }.frame(maxHeight:320)
      }.card()
      if radio.authorized {
        Text("Screen lock checks").font(.headline)
        Text("These checks only read settings. Firmware 2.1.1_0016 may not respond.").foregroundStyle(TileInk.secondary)
        ForEach([Property.lock, Property.page], id: \.self) { key in
          HStack {
            Text(key.title)
            Spacer()
            Text(radio.results[key] ?? "Unchecked").foregroundStyle(TileInk.secondary)
            Button("Read") { radio.retrySetting(key) }.disabled(radio.busy)
          }
        }
      }
    }
  }
}

struct AccessPanel: View {
  @EnvironmentObject var radio: Radio
  @State private var secret = ""
  @State private var importIssue = false
  private func importToken() {
    let panel = NSOpenPanel()
    panel.title = "Choose a text file containing only this cable’s token"
    panel.allowedContentTypes = [.plainText]
    panel.allowsMultipleSelection = false
    panel.canChooseDirectories = false
    guard panel.runModal() == .OK, let url = panel.url else { return }
    secret = ""
    importIssue = true
    guard let info = try? url.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey]),
          info.isRegularFile == true, let size = info.fileSize, (24...64).contains(size),
          let file = try? FileHandle(forReadingFrom: url) else { return }
    defer { try? file.close() }
    guard let data = try? file.read(upToCount: 65), let token = singleToken(data) else { return }
    secret = token
    importIssue = false
  }
  @State private var remember = false
  var body: some View {
    VStack(alignment:.leading,spacing:10) {
      if radio.loginFailed {
        Label("Authentication failed",systemImage:"exclamationmark.triangle.fill").font(.headline).foregroundStyle(.red)
      }
      Label(radio.access,systemImage:"lock.fill")
      if !radio.busy {
        Text(
          "Use the 12-byte Standard BLE device token for this cable. A Xiaomi account password or a 16-byte beacon key will not work. Keep this private."
        ).foregroundStyle(TileInk.secondary)
        HStack {
          SecureField("24 hexadecimal characters", text: $secret).textFieldStyle(.roundedBorder)
          Button("Open token file…") { importToken() }
          Button(radio.loginFailed ? "Retry with token" : "Authenticate") {
            radio.startLogin(secret, remember: remember)
            secret = ""
          }
          .disabled(hexToken(secret) == nil)
          if radio.hasKey {
            Button(radio.loginFailed ? "Retry saved key" : "Use saved key") {
              secret = ""
              radio.startLogin("", remember: true)
            }
          }
        }
        if importIssue && secret.isEmpty {
          Text("Choose a plain text file with just one 24-character hex token.").foregroundStyle(gold)
        }
        Text("Cuktech works locally. It cannot retrieve a token from your Xiaomi account.").font(.caption)
        Toggle("Save verified key in Keychain and reuse on reconnect", isOn: $remember)
          .toggleStyle(SettingsSwitchStyle())
      }
    }.card().onDisappear { secret = "" }
  }
}

struct LiveControls: View {
  @EnvironmentObject var radio: Radio
  @EnvironmentObject var studio: Studio
  private var busy:Bool { !studio.demo && radio.busy }
  private func shown(_ key:Property) -> Int? {
    studio.demo ? studio.controls.properties[key] : radio.shown(key)
  }
  private func writable(_ key:Property) -> Bool { studio.demo || radio.settings[key] != nil }
  private func apply(_ key:Property,_ value:Int) {
    guard studio.demo else { radio.apply(key,value); return }
    switch key {
    case .safe1: studio.controls.safe1 = value == 1
    case .safe2: studio.controls.safe2 = value == 1
    case .ufcs1: studio.controls.ufcs1 = value == 1
    case .ufcs2: studio.controls.ufcs2 = value == 1
    case .scp2: studio.controls.scp2 = value == 1
    case .display: studio.controls.display = value == 1
    case .brightness: studio.controls.brightness = value
    case .lock: studio.controls.lock = value == 1
    case .interval: studio.controls.interval = value
    case .page: studio.controls.page = value
    default: break
    }
  }
  @State private var level = 50.0
  private func settingLabel(_ title:String,_ key:Property) -> some View {
    HStack(spacing:5) {
      Text(title)
      Text("Cached").font(.caption2).foregroundStyle(TileInk.secondary)
        .opacity(!writable(key) && shown(key) != nil ? 1 : 0)
    }.fixedSize()
  }
  private func toggle(_ title:String,_ key:Property) -> some View {
    HStack {
      settingLabel(title,key)
      Spacer()
      if let value = shown(key) {
        Toggle(title,isOn:Binding(get:{ value == 1 },set:{ apply(key,$0 ? 1 : 0) }))
          .labelsHidden().controlSize(.small).accessibilityLabel(title).disabled(!writable(key))
      } else { Text("—").foregroundStyle(TileInk.secondary) }
    }.frame(height:24)
  }
  @AppStorage("cableSettingsExpanded") private var expanded = true
  private func cell(_ title:String,_ key:Property) -> some View {
    VStack(spacing:1) {
      if let value = shown(key) {
        Toggle(title,isOn:Binding(get:{ value == 1 },set:{ apply(key,$0 ? 1 : 0) }))
          .labelsHidden().accessibilityLabel(title).help(title)
          .disabled(!writable(key))
      } else { Text("—").foregroundStyle(TileInk.secondary) }
    }.frame(width:50,height:20)
      .overlay(alignment:.bottom) {
        if shown(key) != nil && !writable(key) {
          Text("Cached").font(.caption2).foregroundStyle(TileInk.secondary).offset(y:11)
        }
      }.padding(.bottom,7)
  }
  private var charging: some View {
    Grid(horizontalSpacing:16,verticalSpacing:4) {
      GridRow {
        Text("Charging mode").font(.headline).frame(maxWidth:.infinity,alignment:.leading)
          .gridColumnAlignment(.leading)
        Text("OUT1").bold().foregroundStyle(aqua).frame(maxWidth:.infinity)
        Text("OUT2").bold().foregroundStyle(gold).frame(maxWidth:.infinity)
      }
      Divider()
      GridRow {
        Text("Safe charging")
        cell("OUT1 safe charging",.safe1)
        cell("OUT2 safe charging",.safe2)
      }
      Divider()
      GridRow {
        Text("UFCS")
        cell("OUT1 UFCS",.ufcs1)
        cell("OUT2 UFCS",.ufcs2)
      }
      Divider()
      GridRow {
        Text("SCP")
        Text("—").foregroundStyle(TileInk.secondary).help("SCP is available on OUT2 only")
        cell("OUT2 SCP",.scp2)
      }
    }.controlSize(.small)
  }
  private var display:some View {
    VStack(alignment:.leading,spacing:7) {
      Label("Display",systemImage:"display").font(.headline)
      toggle("Screen display", .display)
      Group {
        if let current = shown(.brightness) {
          HStack {
            settingLabel("Brightness",.brightness)
            Image(systemName:"sun.min").accessibilityHidden(true)
            Slider(value:$level,in:10...100,step:1)
              .tint(aqua)
              .help("Adjust brightness from 10% to 100%, then choose Apply.")
              .accessibilityHint("Choose Apply to update the cable.")
              .accessibilityLabel("Brightness").accessibilityValue("\(Int(level))%")
            Image(systemName:"sun.max").accessibilityHidden(true)
            Text("\(Int(level))%").foregroundStyle(aqua).bold().readingColumn(48)
            Button("Apply") { apply(.brightness,Int(level)) }.accessibilityLabel("Apply brightness").disabled(current == Int(level) || !writable(.brightness))
          }.disabled(!writable(.brightness)).onAppear { level = Double(min(100,max(10,current))) }
            .onChange(of: current) { _, n in level = Double(min(100,max(10,n))) }
          .frame(height:26)
        } else { LabeledContent("Brightness", value: "—").frame(height:26) }
        if shown(.lock) == 1, let page = shown(.page) {
          HStack {
            settingLabel("Screen",.page)
            Spacer()
            Picker("Screen",selection: Binding(get: {page}, set: {apply(.page,$0)})) {
              Text("Main").tag(0)
              Text("OUT1 + OUT2").tag(1)
            }.labelsHidden().pickerStyle(.segmented).fixedSize().disabled(!writable(.page) || !writable(.lock))
          }
        } else if let interval = shown(.interval) {
          HStack {
            settingLabel("Rotation interval",.interval)
            Spacer()
            Picker("Rotation interval",selection: Binding(get: {interval}, set: {apply(.interval,$0)})) {
              if interval == 0 { Text("Off").tag(0) }
              ForEach([2,5,8,10], id: \.self) { Text("\($0)s").tag($0) }
            }.labelsHidden().pickerStyle(.segmented).fixedSize().disabled(shown(.lock) == 1 || !writable(.interval))
          }
        }
        if shown(.lock) != nil { toggle("Interface lock", .lock) }
      }.disabled(studio.demo && !studio.controls.display)
    }.padding(12).background(TileInk.raised,in:ConcentricRectangle(corners:.concentric(minimum:.fixed(10)),isUniform:true))
  }
  private var status:some View {
    let count = Property.settings.filter { writable($0) }.count
    return HStack(spacing:6) {
      if busy { ProgressView().controlSize(.small) }
      else { Image(systemName:"info.circle").accessibilityHidden(true) }
      Text(studio.demo ? "Demo" : "\(count) setting\(count == 1 ? "" : "s") available").monospacedDigit()
    }.foregroundStyle(TileInk.secondary).fixedSize()
  }
  var body:some View {
    if !expanded {
      CollapsedMonitorCard(title:"Cable settings",expanded:$expanded) { status }
    } else {
      VStack(alignment:.leading,spacing:8) {
        HStack(spacing:9) {
          CollapseMonitorCard(title:"Cable settings",expanded:$expanded)
          Label("Cable settings",systemImage:"slider.horizontal.3").font(.headline)
          Spacer()
          status
          if !studio.demo {
            Button { radio.loadSettings() } label: { Image(systemName:"arrow.clockwise") }
              .accessibilityLabel("Refresh settings").help("Refresh settings").disabled(busy)
          }
        }
        if !studio.demo && !radio.settingNote.isEmpty && !radio.settingNote.hasPrefix("Available settings") && !radio.settingNote.hasPrefix("Received ") {
          Text(radio.settingNote).font(.callout)
        }
        Text("Changing charging modes may briefly interrupt power. Unavailable settings show a dash.")
          .font(.callout).foregroundStyle(TileInk.secondary)
        charging.disabled(busy)
        display.disabled(busy)
      }.card(verticalPadding:12)
    }
  }
}

struct EnergySummary: View {
  @EnvironmentObject var radio: Radio
  let session: Session
  var showLive = false
  @AppStorage("monitor.sampling") private var monitorSampling = false
  @State private var detailSampling = false
  private func item(_ label: String, _ value: String, _ ink:Color = .primary) -> some View {
    VStack(alignment:.leading,spacing:5) {
      Text(label).font(.callout).foregroundStyle(TileInk.secondary)
      Text(value).font(.headline).monospacedDigit().foregroundStyle(ink)
    }.frame(maxWidth:.infinity,alignment:.leading)
  }
  var body: some View {
    VStack(alignment:.leading,spacing:12) {
      Text("Combined session energy").font(.title3.bold())
      if showLive {
        block("Live · 5 s average") {
          HStack {
            item("Efficiency", number(radio.powerRatio?.efficiency) + "%", Ink.efficiency)
            item("Power loss", number(radio.powerRatio?.loss,2) + " W", Ink.loss)
          }
        }
      }
      block("Session totals · both outputs") {
        HStack {
          item("Session input",number(session.paired > 0 ? session.inputWh : nil,3) + " Wh", Ink.input)
          item("Conversion loss",number(session.loss,3) + " Wh", Ink.loss)
          item("Session efficiency",number(session.displayEfficiency) + "%", Ink.efficiency)
          Button {
            if showLive { monitorSampling = true } else { detailSampling = true }
          } label: {
            item("Coverage",number(session.coverage) + "%",Ink.output).contentShape(Rectangle())
          }.buttonStyle(.plain).help("Show sampling details").accessibilityHint("Opens sampling details")
        }
        Divider()
        HStack {
          Text("Energy estimated during gaps").font(.callout)
          Spacer()
          Text(number(session.estimatedWh,3) + " Wh").font(.headline).monospacedDigit().foregroundStyle(Ink.output)
        }
        Text("Output totals already include estimates for gaps over 2 seconds and up to 5 seconds.")
          .font(.caption).foregroundStyle(TileInk.secondary)
        if let loss = session.loss, loss < 0 {
          Text("Output exceeds measured input. Check the timing of the readings.").foregroundStyle(gold)
        }
      }
      DisclosureGroup(isExpanded:showLive ? $monitorSampling : $detailSampling) {
        SamplingSummary(session:session,monitor:showLive).id(session.id).padding(.top,8)
      } label: {
        Text("Sampling").recordingControl(leading:20)
      }
    }
  }
  private func block<Content:View>(_ label:String,@ViewBuilder content:()->Content) -> some View {
    VStack(alignment:.leading,spacing:9) {
      Text(label).font(.headline).accessibilityAddTraits(.isHeader)
      content()
    }.frame(maxWidth:.infinity,alignment:.leading).padding(12)
      .background(Color.primary.opacity(0.045),in:ConcentricRectangle(corners:.concentric(minimum:.fixed(10)),isUniform:true))
  }
}

struct SamplingSummary: View {
  @EnvironmentObject private var studio: Studio
  let session: Session
  let monitor: Bool
  @State private var nextGap = 0
  private var excluded:Int { session.gaps - session.shortGaps }
  @ViewBuilder private var excludedCount:some View {
    if excluded > 0 {
      Button {
        studio.inspectExclusion(session,monitor:monitor,index:nextGap % excluded)
        nextGap = (nextGap + 1) % excluded
      } label: {
        HStack(spacing:5) {
          Text("Excluded intervals")
          Text(String(excluded)).foregroundStyle(Ink.output)
          Image(systemName:"chart.xyaxis.line").foregroundStyle(Ink.output)
        }.contentShape(Rectangle())
      }.buttonStyle(.plain).help("Show excluded interval \(nextGap % excluded + 1) of \(excluded) in the graph")
        .accessibilityHint("Open the graph. Click again to advance through the gaps.")
    } else { LabeledContent("Excluded intervals",value:"0") }
  }
  var body: some View {
    Grid(alignment:.leading,horizontalSpacing:32,verticalSpacing:10) {
      GridRow {
        LabeledContent("Samples",value:String(session.sampleCount))
        LabeledContent("Duration",value:recordingDuration(session.duration))
        LabeledContent("Paired time",value:number(session.paired) + " s")
      }
      if session.intervals > 0 {
        GridRow {
          LabeledContent("Average interval",value:number(session.duration / Double(session.intervals),3) + " s")
          LabeledContent("Minimum",value:number(session.minInterval,3) + " s")
          LabeledContent("Maximum",value:number(session.maxInterval,3) + " s")
        }
      } else { Text("Waiting for two readings") }
      Divider()
      GridRow {
        LabeledContent("Estimated intervals",value:String(session.shortGaps))
        LabeledContent("Estimated time",value:number(max(0,session.duration-session.covered-session.skipped)) + " s")
      }
      GridRow {
        excludedCount
        LabeledContent("Excluded time",value:number(session.skipped) + " s")
      }
      Text("Coverage counts intervals up to 2 s between the first and latest samples. Totals include estimates for intervals over 2 s through 5 s. Longer gaps and marked interruptions are excluded. Input, loss and efficiency use paired readings only.")
        .foregroundStyle(TileInk.secondary).fixedSize(horizontal:false,vertical:true).gridCellUnsizedAxes(.horizontal)
    }.font(.callout).monospacedDigit()
  }
}

private struct SettingTitle: View {
  let label:String
  let detail:String
  init(_ label:String,_ detail:String) {
    self.label = label
    self.detail = detail
  }
  var body: some View {
    VStack(alignment:.leading,spacing:3) {
      SettingsText(label)
      SettingsText(detail).font(.callout).foregroundStyle(TileInk.secondary).fixedSize(horizontal:false,vertical:true)
    }.accessibilityElement(children:.combine)
  }
}

private struct IdleSettings: View {
  @AppStorage("idleEnabled") private var enabled = true
  @AppStorage("idleDiscard") private var discard = true
  @AppStorage("idleThreshold") private var threshold = 0.1
  @AppStorage("idleConfirmation") private var confirmation = 3.0
  @AppStorage("idleTimeout") private var timeout = 120.0
  @AppStorage("idleBefore") private var before = 5.0
  @AppStorage("idleAfter") private var after = 5.0
  @State private var info = false
  @State private var undo: (old:IdlePolicy,new:IdlePolicy)?
  private var policy: IdlePolicy {
    IdlePolicy(enabled:enabled,discard:discard,threshold:threshold,timeout:timeout,before:before,after:after,confirmation:confirmation)
  }
  private var currentName: String {
    guard let match = ActivityPreset.matching(policy) else { return "Custom" }
    return match == .standard ? "Defaults" : match.rawValue
  }
  private func apply(_ p: IdlePolicy) {
    threshold = p.threshold; confirmation = p.confirmation; timeout = p.timeout
    before = p.before; after = p.after; discard = p.discard
  }
  var body:some View {
    Text(enabled ? "\(threshold.formatted(.number.precision(.fractionLength(2...3)))) W threshold · \(recordingDuration(timeout)) idle timeout" : "Continuous recording")
      .font(.callout.weight(.medium)).foregroundStyle(aqua)
    HStack {
      SettingTitle("Automatic idle detection",enabled ? "Record charging activity and skip long idle periods." : "Record continuously, including idle periods.")
      Button { info.toggle() } label: { Image(systemName:"info.circle") }
        .buttonStyle(.plain).accessibilityLabel("How automatic idle detection works")
        .popover(isPresented:$info) {
          VStack(alignment:.leading,spacing:10) {
            Text("Automatic idle detection").font(.headline)
            Text("Either output can start a recording. Power must stay above the threshold for the confirmation period. Zero starts immediately.")
            Text("Both outputs must stay idle for the timeout. Shorter pauses stay in the recording. The buffers keep readings before and after activity.")
            Text("Discard idle-only recordings skips sessions without confirmed activity. Turning off idle detection records continuously.")
          }.padding().frame(width:350)
        }
      Spacer()
      if let undo {
        Button("Undo") { apply(undo.old); self.undo = nil }
          .disabled(policy != undo.new).help("Undo recording preset")
      }
      Menu("Presets") {
        Text("Current · " + currentName)
        Divider()
        ForEach([ActivityPreset.short,.sensitive,.extended,.standard],id:\.self) { preset in
          Button(preset.rawValue) {
            let old = policy, new = preset.applying(to:old)
            apply(new)
            undo = (old,new)
          }.disabled(preset.applying(to:policy) == policy)
        }
      }.menuStyle(.button).menuIndicator(.hidden).buttonStyle(SettingsMenuButton()).help("Current settings · " + currentName)
      Toggle("Automatic idle detection",isOn:$enabled).labelsHidden().toggleStyle(.switch).controlSize(.small)
    }.onChange(of:policy) { _, p in if undo?.new != p { undo = nil } }
    if enabled {
      Divider()
      ActivityMenu(option:.threshold,value:$threshold,detail:"Either output can start a recording.")
      ActivityMenu(option:.confirmation,value:$confirmation,detail:"How long power must stay above the threshold. Set to zero for an immediate start.")
      ActivityMenu(option:.timeout,value:$timeout,detail:"Stop after both outputs stay idle this long. Shorter pauses stay in the recording.")
      Divider()
      SettingsText("Recording buffers").font(.subheadline.weight(.semibold))
      ActivityMenu(option:.before,value:$before,detail:"Keep readings leading up to the first active sample.")
      ActivityMenu(option:.after,value:$after,detail:after > timeout
        ? "Live recording stops at the idle timeout."
        : "Keep readings after the last active sample.")
      Divider()
      Toggle(isOn:$discard) { SettingTitle("Discard idle-only recordings","Skip recordings that never reach confirmed activity.") }.toggleStyle(SettingsSwitchStyle())
    }
  }
}

// Size the menu button itself, including the background and disclosure arrow.
struct SettingsMenuButton: ButtonStyle {
  var iconOnly = false
  func makeBody(configuration:Configuration) -> some View {
    HStack(spacing:6) {
      configuration.label
      if !iconOnly {
        Spacer(minLength:0)
        Image(systemName:"chevron.down").font(.caption2.bold()).accessibilityHidden(true)
      }
    }
    .padding(.horizontal,10).frame(width:iconOnly ? 38 : 116,height:24)
    .foregroundStyle(aqua)
    .background(aqua.opacity(configuration.isPressed ? 0.18 : 0.07),in:RoundedRectangle(cornerRadius:6))
    .contentShape(Rectangle())
  }
}

private struct ActivityMenu: View {
  let option:ActivitySetting
  @Binding var value:Double
  let detail:String
  @State private var editing = false
  @State private var draft = ""
  @FocusState private var focused:Bool

  private func display(_ v:Double) -> String {
    if option == .threshold { return v.formatted(.number.precision(.fractionLength(2...3))) + " W" }
    return recordingDuration(v)
  }
  private func edit() {
    draft = option == .threshold ? String(value) : String(Int(value))
    editing = true
  }

  var body:some View {
    HStack(spacing:12) {
      SettingTitle(option.rawValue,detail)
      Spacer(minLength:10)
      Menu {
        ForEach(option.presets,id:\.self) { preset in
          Button { value = preset } label: {
            if preset == value { Label(display(preset),systemImage:"checkmark") }
            else { Text(display(preset)) }
          }
        }
        Divider()
        Button(action:edit) {
          LabeledContent("Custom…",value:option == .threshold ? "Enter watts" : "Enter seconds")
        }
      } label: {
        Text(display(value)).monospacedDigit().lineLimit(1).minimumScaleFactor(0.85)
      }
      .menuStyle(.button).menuIndicator(.hidden).buttonStyle(SettingsMenuButton())
      .accessibilityLabel(option.rawValue).accessibilityValue(display(value))
      Button(action:edit) {
        Image(systemName:"pencil")
          .font(.system(size:12,weight:.medium))
          .foregroundStyle(TileInk.secondary)
          .frame(width:22,height:24).contentShape(Rectangle())
      }
        .buttonStyle(.plain).help("Edit " + option.rawValue.lowercased())
        .accessibilityLabel("Edit " + option.rawValue.lowercased())
      .popover(isPresented:$editing) {
        let parsed = option.parse(draft)
        VStack(alignment:.leading,spacing:12) {
          Text(option.rawValue).font(.headline)
          TextField(option == .threshold ? "Watts" : "Seconds",text:$draft)
            .focused($focused).textFieldStyle(.roundedBorder)
          Text(detail).font(.callout).foregroundStyle(.secondary)
          Text(option.hint).font(.callout).foregroundColor(parsed == nil ? .orange : .secondary)
          HStack {
            if let parsed { Text(display(parsed)).monospacedDigit() }
            Spacer()
            Button("Cancel") { editing = false }.keyboardShortcut(.cancelAction)
            Button("Save") {
              if let parsed { value = parsed; editing = false }
            }.keyboardShortcut(.defaultAction).disabled(parsed == nil)
          }
        }.frame(width:275).padding().onAppear { focused = true }
      }
    }
  }
}

private enum SettingsSearchKey: EnvironmentKey { static let defaultValue = "" }
extension EnvironmentValues {
  var settingsSearch: String {
    get { self[SettingsSearchKey.self] }
    set { self[SettingsSearchKey.self] = newValue }
  }
}

struct SettingsText: View {
  @Environment(\.settingsSearch) private var search
  let text: String
  init(_ text: String) { self.text = text }
  var body: some View {
    var result = AttributedString(text)
    for term in SettingsQuery(search).terms {
      var start = text.startIndex
      while start < text.endIndex,
            let range = text.range(of:term, options:[.caseInsensitive,.diacriticInsensitive],range:start..<text.endIndex),
            range.upperBound > start {
        if let span = Range(range,in:result) { result[span].backgroundColor = aqua.opacity(0.28) }
        start = range.upperBound
      }
    }
    return Text(result)
  }
}

struct SettingsToolbar: View {
  @Environment(\.colorScheme) private var scheme
  @Binding var search: String
  @FocusState private var focused: Bool
  private func expand(_ value: Bool) {
    for title in SettingsQuery.sections.keys {
      UserDefaults.standard.set(value,forKey:"settings."+title)
    }
  }
  var body: some View {
    HStack {
      Button { focused = true } label: { Image(systemName:"magnifyingglass") }
        .buttonStyle(.plain).keyboardShortcut("f",modifiers:.command).accessibilityLabel("Find settings")
      TextField("Search settings",text:$search).textFieldStyle(.plain).focused($focused)
        .onExitCommand { if search.isEmpty { focused = false } else { search = "" } }
      if !search.isEmpty {
        Button { search = ""; focused = true } label: { Image(systemName:"xmark.circle.fill") }
          .buttonStyle(.plain).accessibilityLabel("Clear settings search")
      }
      Divider().frame(height:16)
      Group {
        Button("Expand All") { expand(true) }
        Button("Collapse All") { expand(false) }
      }.disabled(SettingsQuery(search).active)
    }.padding(10).background(scheme == .dark ? Midnight.raised : Color.secondary.opacity(0.1),in:RoundedRectangle(cornerRadius:10))
  }
}

private struct ConnectionDefaults: View {
  @EnvironmentObject var radio: Radio
  @State private var previous: (Bool,Bool)?
  private var defaults: Bool { radio.autoLaunch && radio.retry }
  var body: some View {
    Menu {
      Button("Restore connection defaults") {
        previous = (radio.autoLaunch,radio.retry)
        radio.autoLaunch = true
        radio.retry = true
      }.disabled(defaults)
      if let previous {
        Button("Undo restore") {
          radio.autoLaunch = previous.0
          radio.retry = previous.1
          self.previous = nil
        }.disabled(!defaults)
      }
      Divider()
      Text("Restores launch and reconnect only.")
    } label: { Image(systemName:"ellipsis") }
      .menuStyle(.button).menuIndicator(.hidden).buttonStyle(SettingsMenuButton(iconOnly:true)).accessibilityLabel("Connection options")
      .onChange(of:defaults) { _, value in if !value { previous = nil } }
  }
}

private struct StorageSettings: View {
  @EnvironmentObject var studio: Studio
  @State private var cache: DiskUsage?
  @State private var local: DiskUsage?
  private func describe(_ usage: DiskUsage?, _ noun: String) -> String {
    guard let usage else { return "Size unavailable" }
    if usage.count == 0 { return "No " + noun + "s" }
    let size = ByteCountFormatter.string(fromByteCount:usage.bytes,countStyle:.file)
    return String(usage.count) + " " + noun + (usage.count == 1 ? "" : "s") + " · " + size
  }
  var body: some View {
    VStack(alignment:.leading,spacing:12) {
      HStack {
        SettingTitle("Recording previews",describe(cache,"cached preview"))
        Spacer()
        Text(studio.cacheStatus).font(.caption).foregroundStyle(.secondary)
        Button("Clear Cache") { studio.clearPreviews() }
          .disabled(cache?.count == 0 || studio.cacheStatus == "Clearing…")
          .help("Clears generated previews. Recordings and sync settings are kept.")
      }
      Divider()
      HStack {
        SettingTitle("Local recordings",describe(local,"local recording"))
        Spacer()
        Button("Show in Finder") { NSWorkspace.shared.open(studio.store.directory) }
          .disabled(local == nil)
      }
    }.task(id:studio.cacheStatus) {
      let folder = studio.store.directory, previews = studio.previews.directory
      while !Task.isCancelled {
        let usage = await Task.detached(priority:.utility) {
          (try? DiskUsage.read(folder,extension:"ctz"),try? DiskUsage.read(previews,extension:"json"))
        }.value
        guard !Task.isCancelled else { return }
        local = usage.0; cache = usage.1
        do { try await Task.sleep(for:.seconds(10)) } catch { return }
      }
    }
  }
}
