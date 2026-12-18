import AppKit
import SwiftUI

@main struct RecordingFilterChecks {
  @MainActor static func main() {
    _ = NSApplication.shared
    var order = "Newest"
    var port = 0
    var pending = false
    func control(sync: Bool) -> RecordingFilters {
      RecordingFilters(order:Binding(get:{ order },set:{ order = $0 }),
                       port:Binding(get:{ port },set:{ port = $0 }),
                       pendingOnly:Binding(get:{ pending },set:{ pending = $0 }),
                       syncEnabled:sync) { port = 0; pending = false }
    }
    let coordinator = control(sync:false).makeCoordinator()
    let button = coordinator.button
    let menu = button.menu!
    let sort = menu.item(withTitle:"Sort by")!.submenu!
    let output = menu.item(withTitle:"Output")!.submenu!
    let energy = sort.item(withTitle:"Energy")!
    let second = output.item(withTitle:"OUT2")!
    let unsynced = menu.item(withTitle:"Unsynced only")!
    precondition(!unsynced.isEnabled)
    for _ in 0..<100 {
      coordinator.update(control(sync:false),enabled:true)
      precondition(button.menu === menu)
      precondition(menu.item(withTitle:"Sort by")?.submenu === sort)
      precondition(menu.item(withTitle:"Output")?.submenu === output)
      precondition(sort.item(withTitle:"Energy") === energy && output.item(withTitle:"OUT2") === second)
    }
    sort.performActionForItem(at:sort.index(of:energy))
    output.performActionForItem(at:output.index(of:second))
    coordinator.update(control(sync:true),enabled:true)
    precondition(order == "Energy" && port == 2 && unsynced.isEnabled)
    precondition(menu.item(withTitle:"Sort by")?.subtitle == "Energy")
    precondition(menu.item(withTitle:"Output")?.subtitle == "OUT2")
    precondition(energy.state == .on && second.state == .on)
    menu.performActionForItem(at:menu.index(of:unsynced))
    precondition(pending)
    menu.performActionForItem(at:menu.indexOfItem(withTitle:"Clear filters"))
    coordinator.update(control(sync:true),enabled:false)
    precondition(!button.isEnabled && !pending && port == 0 && order == "Energy")
    precondition(output.item(withTitle:"Any output")?.state == .on)
    print("Recording filter menu checks passed")
  }
}
