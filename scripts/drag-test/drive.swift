import Cocoa

// Drives the DragTest window with real CGEvent mouse input and checks that the
// window moves only when dragging from the header drag region.
// Requires Accessibility permission for the host terminal/IDE (to post events).

func findWindow() -> CGRect? {
    let list = CGWindowListCopyWindowInfo([.optionOnScreenOnly], kCGNullWindowID) as? [[String: Any]] ?? []
    for w in list where (w[kCGWindowName as String] as? String) == "DragTest"
        || ((w[kCGWindowOwnerName as String] as? String) == "dragtest" && (w[kCGWindowLayer as String] as? Int) == 0) {
        if let b = w[kCGWindowBounds as String] as? [String: CGFloat] {
            return CGRect(x: b["X"]!, y: b["Y"]!, width: b["Width"]!, height: b["Height"]!)
        }
    }
    return nil
}

func post(_ type: CGEventType, _ p: CGPoint, clickState: Int64 = 1) {
    let e = CGEvent(mouseEventSource: nil, mouseType: type, mouseCursorPosition: p, mouseButton: .left)!
    e.setIntegerValueField(.mouseEventClickState, value: clickState)
    e.post(tap: .cghidEventTap)
}

func drag(from start: CGPoint, dx: CGFloat, dy: CGFloat) {
    post(.mouseMoved, start); usleep(150_000)
    post(.leftMouseDown, start); usleep(150_000)
    let steps = 20
    for i in 1...steps {
        let p = CGPoint(x: start.x + dx * CGFloat(i) / CGFloat(steps), y: start.y + dy * CGFloat(i) / CGFloat(steps))
        post(.leftMouseDragged, p); usleep(20_000)
    }
    post(.leftMouseUp, CGPoint(x: start.x + dx, y: start.y + dy)); usleep(500_000)
}

guard AXIsProcessTrusted() else {
    print("SKIP: Accessibility permission not granted to this process; cannot post mouse events.")
    exit(2)
}
guard var frame = findWindow() else { print("FAIL: DragTest window not found"); exit(1) }
print("initial frame: \(frame)")

// Warm-up click in body so the app/window is active (does not move the window).
post(.mouseMoved, CGPoint(x: frame.midX, y: frame.maxY - 20)); usleep(100_000)

struct Case { let name: String; let point: (CGRect) -> CGPoint; let shouldMove: Bool }
let cases = [
    Case(name: "header empty area (centre)", point: { CGPoint(x: $0.minX + 300, y: $0.minY + 28) }, shouldMove: true),
    Case(name: "header top edge (titlebar zone, y=4)", point: { CGPoint(x: $0.minX + 300, y: $0.minY + 4) }, shouldMove: true),
    Case(name: "header left of title (x=120, y=28)", point: { CGPoint(x: $0.minX + 120, y: $0.minY + 28) }, shouldMove: true),
    Case(name: "no-drag control (button)", point: { CGPoint(x: $0.maxX - 16 - 60, y: $0.minY + 28) }, shouldMove: false),
    Case(name: "body content", point: { CGPoint(x: $0.minX + 400, y: $0.minY + 200) }, shouldMove: false),
]

var failures = 0
for c in cases {
    let before = findWindow()!
    drag(from: c.point(before), dx: 60, dy: 40)
    let after = findWindow()!
    let moved = abs(after.minX - before.minX - 60) < 3 && abs(after.minY - before.minY - 40) < 3
    let stayed = after.origin == before.origin
    let ok = c.shouldMove ? moved : stayed
    print("\(ok ? "PASS" : "FAIL"): \(c.name) -> expected \(c.shouldMove ? "move" : "stay"), delta=(\(after.minX - before.minX), \(after.minY - before.minY))")
    if !ok { failures += 1 }
    frame = after
}
exit(failures == 0 ? 0 : 1)
