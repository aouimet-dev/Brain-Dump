import Cocoa
import WebKit

// ==============================================================================
// Window dragging for a WKWebView that fills a .fullSizeContentView window.
//
// Why dragging fails by default:
//   1. CSS `-webkit-app-region: drag` is a Chromium/Electron feature; WebKit
//      silently ignores it.
//   2. With `.fullSizeContentView` the web view sits under the (transparent)
//      titlebar, so it receives every mouse-down there instead of the window.
//   3. `NSWindow.isMovableByWindowBackground` only works for views whose
//      `mouseDownCanMoveWindow` is true; WKWebView returns false.
//
// Solution (same pattern as Tauri/wry):
//   - WKWebView subclass remembers the last native mouse-down event.
//   - An injected user script emulates `-webkit-app-region` using CSS classes:
//     mouse-down on `.window-drag-region` (and not inside a control or
//     `.window-no-drag`) posts "drag" to the native side.
//   - Native side calls `window.performDrag(with:)` with the remembered event,
//     which hands the drag to the window server (Spaces, snapping, edge
//     tiling, etc. all work). Double-click honours the system preference
//     (zoom / minimize / nothing).
// ==============================================================================

final class DraggableWebView: WKWebView {
    /// Last native left-mouse-down delivered to the web view.
    fileprivate(set) var lastMouseDown: NSEvent?

    override func mouseDown(with event: NSEvent) {
        lastMouseDown = event
        super.mouseDown(with: event)
    }
}

final class WindowDragHandler: NSObject, WKScriptMessageHandler {
    static let messageName = "windowDrag"

    private weak var webView: DraggableWebView?

    init(webView: DraggableWebView) {
        self.webView = webView
        super.init()
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard message.body as? String == "drag",
              let webView = webView,
              let window = webView.window,
              let event = webView.lastMouseDown,
              NSEvent.pressedMouseButtons & 1 != 0 // button must still be down
        else { return }

        if event.clickCount == 2 {
            performTitlebarDoubleClickAction(on: window)
        } else {
            window.performDrag(with: event)
        }
    }

    /// Mirrors a native titlebar double-click (System Settings > Desktop & Dock).
    private func performTitlebarDoubleClickAction(on window: NSWindow) {
        let global = UserDefaults.standard.persistentDomain(forName: UserDefaults.globalDomain)
        switch global?["AppleActionOnDoubleClick"] as? String {
        case "None": break
        case "Minimize": window.miniaturize(nil)
        default: window.zoom(nil)
        }
    }
}

/// Creates the web view with the drag bridge installed.
func makeDraggableWebView(frame: NSRect, configuration: WKWebViewConfiguration) -> DraggableWebView {
    let webView = DraggableWebView(frame: frame, configuration: configuration)
    let handler = WindowDragHandler(webView: webView)
    configuration.userContentController.add(handler, name: WindowDragHandler.messageName)
    configuration.userContentController.addUserScript(
        WKUserScript(source: windowDragScript, injectionTime: .atDocumentStart, forMainFrameOnly: true)
    )
    return webView
}

private let windowDragScript = """
(function () {
  if (window.__nativeWindowDrag) return;
  window.__nativeWindowDrag = true;
  var INTERACTIVE = 'a,button,input,textarea,select,label,summary,[role="button"],[contenteditable="true"],.window-no-drag';
  var DRAG = '.window-drag-region,[data-window-drag]';
  document.addEventListener('mousedown', function (e) {
    if (e.button !== 0 || !(e.target instanceof Element)) return;
    if (e.target.closest(INTERACTIVE) || !e.target.closest(DRAG)) return;
    e.preventDefault();
    window.webkit.messageHandlers.\(WindowDragHandler.messageName).postMessage('drag');
  }, true);
})();
"""
