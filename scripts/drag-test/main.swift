import Cocoa
import WebKit

// Test harness: same window configuration as Agenda Copilot (fullSizeContentView,
// transparent titlebar, WKWebView filling the window) with a mock header.
// Driven externally by drive.swift (real CGEvent mouse input).

final class TestDelegate: NSObject, NSApplicationDelegate {
    var window: NSWindow!
    var webView: WKWebView!

    func applicationDidFinishLaunching(_ notification: Notification) {
        NSApp.setActivationPolicy(.regular)
        window = NSWindow(
            contentRect: NSRect(x: 200, y: 200, width: 800, height: 500),
            styleMask: [.titled, .closable, .miniaturizable, .resizable, .fullSizeContentView],
            backing: .buffered, defer: false
        )
        window.title = "DragTest"
        window.titleVisibility = .hidden
        window.titlebarAppearsTransparent = true
        window.isReleasedWhenClosed = false
        // Set to true by AGENDA_DRAG_TEST_BASELINE=1 to prove the original approach fails.
        if ProcessInfo.processInfo.environment["AGENDA_DRAG_TEST_BASELINE"] == "1" {
            window.isMovableByWindowBackground = true
            webView = WKWebView(frame: window.contentView!.bounds, configuration: WKWebViewConfiguration())
        } else {
            webView = makeDraggableWebView(frame: window.contentView!.bounds, configuration: WKWebViewConfiguration())
        }
        webView.autoresizingMask = [.width, .height]
        window.contentView?.addSubview(webView)
        webView.loadHTMLString(html, baseURL: nil)
        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
        if ProcessInfo.processInfo.environment["AGENDA_DRAG_SELFTEST"] == "1" {
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { self.selfTest() }
        }
    }

    // Permission-free checks of the drag bridge (no real mouse input needed).
    func selfTest() {
        guard let web = webView as? DraggableWebView else { print("FAIL: not a DraggableWebView"); exit(1) }
        var failures = 0
        func check(_ name: String, _ ok: Bool, _ detail: String = "") {
            print("\(ok ? "PASS" : "FAIL"): \(name) \(detail)")
            if !ok { failures += 1 }
        }

        // 1. Native: a mouse-down delivered through the window reaches DraggableWebView.mouseDown.
        let pt = NSPoint(x: 300, y: window.contentView!.bounds.height - 28) // inside header
        let down = NSEvent.mouseEvent(with: .leftMouseDown, location: pt, modifierFlags: [], timestamp: ProcessInfo.processInfo.systemUptime,
                                      windowNumber: window.windowNumber, context: nil, eventNumber: 1, clickCount: 1, pressure: 1)!
        window.sendEvent(down)
        check("native mouseDown reaches DraggableWebView and is remembered", web.lastMouseDown?.eventNumber == 1)

        // 2. JS: record bridge calls, dispatch DOM mousedown on different targets.
        let js = """
        (function(){
          window.__posts = [];
          var h = window.webkit.messageHandlers.windowDrag;
          var orig = h.postMessage.bind(h);
          h.postMessage = function(m){ window.__posts.push(m); };
          function click(el){ window.__posts.length = 0;
            el.dispatchEvent(new MouseEvent('mousedown', {bubbles:true, cancelable:true, button:0}));
            return window.__posts.length; }
          return JSON.stringify({
            header: click(document.querySelector('header')),
            title: click(document.querySelector('header b')),
            button: click(document.getElementById('btn')),
            noDragWrapper: click(document.querySelector('.window-no-drag')),
            body: click(document.querySelector('main p')),
            input: click(document.querySelector('input')),
            rightButton: (function(){ window.__posts.length=0;
              document.querySelector('header').dispatchEvent(new MouseEvent('mousedown',{bubbles:true,cancelable:true,button:2}));
              return window.__posts.length; })()
          });
        })()
        """
        web.evaluateJavaScript(js) { result, error in
            guard let s = result as? String, let d = try? JSONSerialization.jsonObject(with: Data(s.utf8)) as? [String: Int] else {
                print("FAIL: JS evaluation error \(String(describing: error))"); exit(1)
            }
            check("JS: header mousedown posts 'drag'", d["header"] == 1, "\(d["header"] ?? -1)")
            check("JS: text inside header posts 'drag'", d["title"] == 1, "\(d["title"] ?? -1)")
            check("JS: button does NOT post", d["button"] == 0, "\(d["button"] ?? -1)")
            check("JS: .window-no-drag wrapper does NOT post", d["noDragWrapper"] == 0, "\(d["noDragWrapper"] ?? -1)")
            check("JS: body content does NOT post", d["body"] == 0, "\(d["body"] ?? -1)")
            check("JS: input does NOT post", d["input"] == 0, "\(d["input"] ?? -1)")
            check("JS: right-click in header does NOT post", d["rightButton"] == 0, "\(d["rightButton"] ?? -1)")
            exit(failures == 0 ? 0 : 1)
        }
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { true }
}

// Same structure and class names as frontend/src/App.vue (56px header,
// controls wrapped in .window-no-drag on the right).
private let html = """
<html><head><style>
 body { margin:0; font-family:-apple-system; background:#0d1117; color:#e6edf3; }
 header { height:56px; display:flex; align-items:center; justify-content:space-between;
          background:#161b22; padding:0 16px 0 80px; user-select:none; box-sizing:border-box; }
 .window-drag-region { -webkit-app-region: drag; }
 .window-no-drag { -webkit-app-region: no-drag; }
 #btn { width:120px; height:30px; }
 main { padding:20px; }
</style></head><body>
 <header class="window-drag-region"><b>Agenda Copilot</b>
  <div class="window-no-drag"><button id="btn" onclick="document.title='clicked'">Control</button></div>
 </header>
 <main><p>Body content (must not drag)</p><input value="text field"></main>
</body></html>
"""

let app = NSApplication.shared
let delegate = TestDelegate()
app.delegate = delegate
app.run()
