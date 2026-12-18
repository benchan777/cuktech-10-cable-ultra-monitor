import AppKit
import SwiftUI

// Live readings invalidate SessionsPanel even while AppKit is tracking a submenu.
// Keep the button, menu and all of its items alive for the lifetime of the control.
struct RecordingFilters: NSViewRepresentable {
  @Binding var order: String
  @Binding var port: Int
  @Binding var pendingOnly: Bool
  let syncEnabled: Bool
  let clear: () -> Void

  func makeCoordinator() -> Coordinator { Coordinator(self) }
  func makeNSView(context: Context) -> NSPopUpButton { context.coordinator.button }
  func updateNSView(_ button: NSPopUpButton, context: Context) {
    context.coordinator.update(self, enabled: context.environment.isEnabled)
  }

  @MainActor final class Coordinator: NSObject {
    let button = NSPopUpButton(frame:.zero, pullsDown:true)
    private let label = NSMenuItem()
    private let sort = NSMenu(title:"Sort by")
    private let output = NSMenu(title:"Output")
    private let pending = NSMenuItem(title:"Unsynced only",action:nil,keyEquivalent:"")
    private var filters: RecordingFilters
    private var lastDisplay: (String, Int, Bool, Bool)?

    init(_ filters: RecordingFilters) {
      self.filters = filters
      super.init()
      let menu = NSMenu()
      menu.autoenablesItems = false
      menu.addItem(label) // Pull-down buttons use the first item as the closed title.
      for group in [sort,output] {
        group.autoenablesItems = false
        menu.addItem(withTitle:group.title,action:nil,keyEquivalent:"").submenu = group
      }
      for name in ["Newest","Oldest","Duration","Energy"] {
        sort.addItem(withTitle:name,action:#selector(changeOrder),keyEquivalent:"").target = self
      }
      for (port,name) in ["Any output","OUT1","OUT2"].enumerated() {
        let item = output.addItem(withTitle:name,action:#selector(changePort),keyEquivalent:"")
        item.tag = port
        item.target = self
      }
      pending.target = self
      pending.action = #selector(togglePending)
      menu.addItem(pending)
      menu.addItem(withTitle:"Clear filters",action:#selector(clearFilters),keyEquivalent:"").target = self
      button.menu = menu
      button.autoenablesItems = false
      button.setAccessibilityLabel("Sort and filter recordings")
      update(filters,enabled:true)
    }

    func update(_ value: RecordingFilters, enabled: Bool) {
      filters = value
      if button.isEnabled != enabled { button.isEnabled = enabled }
      let display = (value.order, value.port, value.pendingOnly, value.syncEnabled)
      if let lastDisplay, lastDisplay == display { return }
      lastDisplay = display
      let filtered = value.port != 0 || (value.pendingOnly && value.syncEnabled)
      label.title = value.order
      label.image = NSImage(systemSymbolName:filtered ? "line.3.horizontal.decrease.circle.fill" : "arrow.up.arrow.down",
                            accessibilityDescription:nil)
      button.synchronizeTitleAndSelectedItem()
      button.invalidateIntrinsicContentSize()
      for item in sort.items { check(item,item.title == value.order) }
      for item in output.items { check(item,item.tag == value.port) }
      let selected = output.items.first { $0.tag == value.port }?.title ?? "Any output"
      sort.supermenu?.item(withTitle:sort.title)?.subtitle = value.order
      output.supermenu?.item(withTitle:output.title)?.subtitle = selected
      button.setAccessibilityValue([value.order,selected,value.pendingOnly && value.syncEnabled ? "Unsynced only" : nil]
        .compactMap { $0 }.joined(separator:", "))
      check(pending,value.pendingOnly && value.syncEnabled)
      if pending.isEnabled != value.syncEnabled { pending.isEnabled = value.syncEnabled }
    }

    private func check(_ item: NSMenuItem, _ selected: Bool) {
      let state: NSControl.StateValue = selected ? .on : .off
      if item.state != state { item.state = state }
    }
    @objc private func changeOrder(_ item: NSMenuItem) { filters.order = item.title }
    @objc private func changePort(_ item: NSMenuItem) { filters.port = item.tag }
    @objc private func togglePending() {
      if filters.syncEnabled { filters.pendingOnly.toggle() }
    }
    @objc private func clearFilters() { filters.clear() }
  }
}
