import Cocoa
import WebKit

class AppDelegate: NSObject, NSApplicationDelegate, NSWindowDelegate {
    var window: NSWindow!
    var webView: WKWebView!
    var backendProcess: Process?
    let targetURL = URL(string: "http://localhost:8080")!
    let healthURL = URL(string: "http://localhost:8080/api/dashboard")!

    func applicationDidFinishLaunching(_ notification: Notification) {
        NSApp.setActivationPolicy(.regular)

        setupMenu()
        createWindow()
        startBackendAndLoad()
    }

    func createWindow() {
        let windowWidth: CGFloat = 1260
        let windowHeight: CGFloat = 880
        let screenSize = NSScreen.main?.visibleFrame.size ?? CGSize(width: 1440, height: 900)
        let rect = NSRect(
            x: (screenSize.width - windowWidth) / 2,
            y: (screenSize.height - windowHeight) / 2,
            width: windowWidth,
            height: windowHeight
        )

        window = NSWindow(
            contentRect: rect,
            styleMask: [.titled, .closable, .miniaturizable, .resizable],
            backing: .buffered,
            defer: false
        )
        // Standard macOS title bar: AppKit handles dragging, double-click zoom and resizing natively.
        window.title = "Agenda Copilot"
        window.setFrameAutosaveName("AgendaCopilotMainWindow")
        window.minSize = NSSize(width: 850, height: 600)
        window.delegate = self

        // Configure WebKit
        let config = WKWebViewConfiguration()
        let prefs = WKWebpagePreferences()
        prefs.allowsContentJavaScript = true
        config.defaultWebpagePreferences = prefs
        config.preferences.setValue(true, forKey: "developerExtrasEnabled")

        webView = WKWebView(frame: window.contentView!.bounds, configuration: config)
        webView.autoresizingMask = [.width, .height]
        webView.setValue(false, forKey: "drawsBackground") // clean dark background
        
        window.contentView?.addSubview(webView)
        window.backgroundColor = NSColor(red: 0.07, green: 0.08, blue: 0.12, alpha: 1.0)
        window.center()
        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
    }

    func startBackendAndLoad() {
        // Show initial loading placeholder in WebKit
        let loadingHtml = """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="utf-8">
            <style>
                body {
                    margin: 0;
                    display: flex;
                    flex-direction: column;
                    justify-content: center;
                    align-items: center;
                    height: 100vh;
                    background-color: #0d1117;
                    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                    color: #e6edf3;
                }
                .spinner {
                    width: 48px;
                    height: 48px;
                    border: 4px solid #30363d;
                    border-top: 4px solid #6366f1;
                    border-radius: 50%;
                    animation: spin 0.8s linear infinite;
                    margin-bottom: 20px;
                }
                @keyframes spin { 0% { transform: rotate(0deg); } 100% { transform: rotate(360deg); } }
                h2 { font-size: 20px; margin: 0 0 8px 0; font-weight: 600; }
                p { font-size: 14px; color: #8b949e; margin: 0; }
            </style>
        </head>
        <body class="window-drag-region">
            <div class="spinner"></div>
            <h2>Démarrage d'Agenda Copilot...</h2>
            <p>Initialisation de Spring Boot & SQLite</p>
        </body>
        </html>
        """
        webView.loadHTMLString(loadingHtml, baseURL: nil)

        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            guard let self = self else { return }

            if !self.isBackendHealthy() {
                self.launchBackendJar()
            }

            // Wait until backend answers
            var ready = false
            for _ in 0..<60 {
                if self.isBackendHealthy() {
                    ready = true
                    break
                }
                Thread.sleep(forTimeInterval: 0.5)
            }

            DispatchQueue.main.async {
                if ready {
                    self.webView.load(URLRequest(url: self.targetURL))
                } else {
                    let errorHtml = "<html><body class='window-drag-region' style='background:#0d1117;color:#f87171;font-family:sans-serif;padding:40px;'><h2>Erreur de démarrage</h2><p>Le backend n'a pas pu démarrer dans les temps. Consultez ~/.agenda-copilot/app.log</p></body></html>"
                    self.webView.loadHTMLString(errorHtml, baseURL: nil)
                }
            }
        }
    }

    func isBackendHealthy() -> Bool {
        var request = URLRequest(url: healthURL)
        request.timeoutInterval = 1.0
        let semaphore = DispatchSemaphore(value: 0)
        var healthy = false

        let task = URLSession.shared.dataTask(with: request) { _, response, _ in
            if let httpResponse = response as? HTTPURLResponse, httpResponse.statusCode == 200 {
                healthy = true
            }
            semaphore.signal()
        }
        task.resume()
        _ = semaphore.wait(timeout: .now() + 1.2)
        return healthy
    }

    func launchBackendJar() {
        guard let bundlePath = Bundle.main.resourcePath else { return }
        let jarPath = (bundlePath as NSString).appendingPathComponent("app.jar")
        
        let fileManager = FileManager.default
        let homeDir = fileManager.homeDirectoryForCurrentUser.path
        let logDir = (homeDir as NSString).appendingPathComponent(".agenda-copilot")
        try? fileManager.createDirectory(atPath: logDir, withIntermediateDirectories: true)
        let logPath = (logDir as NSString).appendingPathComponent("app.log")

        let javaCmd = findJavaPath()
        guard let java = javaCmd else {
            DispatchQueue.main.async {
                let alert = NSAlert()
                alert.messageText = "Java 21 Requis"
                alert.informativeText = "Impossible de localiser un environnement d'exécution Java 21+."
                alert.alertStyle = .critical
                alert.runModal()
            }
            return
        }

        let process = Process()
        process.executableURL = URL(fileURLWithPath: java)
        process.arguments = ["-jar", jarPath]
        
        if fileManager.fileExists(atPath: logPath) == false {
            fileManager.createFile(atPath: logPath, contents: nil)
        }
        if let fileHandle = FileHandle(forWritingAtPath: logPath) {
            fileHandle.seekToEndOfFile()
            process.standardOutput = fileHandle
            process.standardError = fileHandle
        }

        do {
            try process.run()
            self.backendProcess = process
        } catch {
            print("Failed to run jar: \(error)")
        }
    }

    func findJavaPath() -> String? {
        // Let macOS locate the most recent installed JVM >= 21
        // (/Library/Java/JavaVirtualMachines, ~/Library/Java/JavaVirtualMachines).
        let javaHome = Process()
        javaHome.executableURL = URL(fileURLWithPath: "/usr/libexec/java_home")
        javaHome.arguments = ["-v", "21+"]
        let pipe = Pipe()
        javaHome.standardOutput = pipe
        javaHome.standardError = Pipe()

        do {
            try javaHome.run()
            let data = pipe.fileHandleForReading.readDataToEndOfFile()
            javaHome.waitUntilExit()
            guard javaHome.terminationStatus == 0,
                  let output = String(data: data, encoding: .utf8) else { return nil }
            let home = output.trimmingCharacters(in: .whitespacesAndNewlines)
            let java = (home as NSString).appendingPathComponent("bin/java")
            return FileManager.default.isExecutableFile(atPath: java) ? java : nil
        } catch {
            return nil
        }
    }

    func setupMenu() {
        let mainMenu = NSMenu()
        
        // App Menu
        let appMenuItem = NSMenuItem()
        let appMenu = NSMenu()
        let appName = "Agenda Copilot"
        appMenu.addItem(withTitle: "À propos de \(appName)", action: #selector(NSApplication.orderFrontStandardAboutPanel(_:)), keyEquivalent: "")
        appMenu.addItem(NSMenuItem.separator())
        appMenu.addItem(withTitle: "Masquer \(appName)", action: #selector(NSApplication.hide(_:)), keyEquivalent: "h")
        let hideOthersItem = NSMenuItem(title: "Masquer les autres", action: #selector(NSApplication.hideOtherApplications(_:)), keyEquivalent: "h")
        hideOthersItem.keyEquivalentModifierMask = [.command, .option]
        appMenu.addItem(hideOthersItem)
        appMenu.addItem(withTitle: "Tout afficher", action: #selector(NSApplication.unhideAllApplications(_:)), keyEquivalent: "")
        appMenu.addItem(NSMenuItem.separator())
        appMenu.addItem(withTitle: "Quitter \(appName)", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q")
        appMenuItem.submenu = appMenu
        mainMenu.addItem(appMenuItem)

        // Edit Menu (Essential for Cut/Copy/Paste/SelectAll in WebKit!)
        let editMenuItem = NSMenuItem()
        let editMenu = NSMenu(title: "Édition")
        editMenu.addItem(withTitle: "Annuler", action: #selector(UndoManager.undo), keyEquivalent: "z")
        editMenu.addItem(withTitle: "Rétablir", action: #selector(UndoManager.redo), keyEquivalent: "Z")
        editMenu.addItem(NSMenuItem.separator())
        editMenu.addItem(withTitle: "Couper", action: #selector(NSText.cut(_:)), keyEquivalent: "x")
        editMenu.addItem(withTitle: "Copier", action: #selector(NSText.copy(_:)), keyEquivalent: "c")
        editMenu.addItem(withTitle: "Coller", action: #selector(NSText.paste(_:)), keyEquivalent: "v")
        editMenu.addItem(withTitle: "Tout sélectionner", action: #selector(NSText.selectAll(_:)), keyEquivalent: "a")
        editMenuItem.submenu = editMenu
        mainMenu.addItem(editMenuItem)

        // View Menu
        let viewMenuItem = NSMenuItem()
        let viewMenu = NSMenu(title: "Présentation")
        let reloadItem = NSMenuItem(title: "Actualiser la page", action: #selector(reloadPage), keyEquivalent: "r")
        viewMenu.addItem(reloadItem)
        viewMenuItem.submenu = viewMenu
        mainMenu.addItem(viewMenuItem)

        // Window Menu
        let windowMenuItem = NSMenuItem()
        let windowMenu = NSMenu(title: "Fenêtre")
        windowMenu.addItem(withTitle: "Placer dans le Dock", action: #selector(NSWindow.miniaturize(_:)), keyEquivalent: "m")
        windowMenu.addItem(withTitle: "Agrandir", action: #selector(NSWindow.zoom(_:)), keyEquivalent: "")
        windowMenuItem.submenu = windowMenu
        mainMenu.addItem(windowMenuItem)

        NSApp.mainMenu = mainMenu
    }

    @objc func reloadPage() {
        webView.reload()
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        return true
    }

    func windowWillClose(_ notification: Notification) {
        shutdownBackend()
    }

    func applicationShouldTerminate(_ sender: NSApplication) -> NSApplication.TerminateReply {
        shutdownBackend()
        return .terminateNow
    }

    func applicationWillTerminate(_ notification: Notification) {
        shutdownBackend()
    }

    private var isTerminated = false

    func shutdownBackend() {
        guard !isTerminated else { return }
        isTerminated = true

        if let process = backendProcess, process.isRunning {
            process.terminate()
            let group = DispatchGroup()
            group.enter()
            DispatchQueue.global().async {
                process.waitUntilExit()
                group.leave()
            }
            _ = group.wait(timeout: .now() + 1.0)
        }

        cleanupPort8080()
    }

    func cleanupPort8080() {
        let lsofPath = FileManager.default.isExecutableFile(atPath: "/usr/sbin/lsof") ? "/usr/sbin/lsof" : "/usr/bin/lsof"
        guard FileManager.default.isExecutableFile(atPath: lsofPath) else { return }

        let lsof = Process()
        lsof.executableURL = URL(fileURLWithPath: lsofPath)
        lsof.arguments = ["-ti", ":8080"]
        let pipe = Pipe()
        lsof.standardOutput = pipe
        lsof.standardError = Pipe()

        do {
            try lsof.run()
            lsof.waitUntilExit()
            let data = pipe.fileHandleForReading.readDataToEndOfFile()
            if let output = String(data: data, encoding: .utf8) {
                let myPid = ProcessInfo.processInfo.processIdentifier
                let pids = output.components(separatedBy: .whitespacesAndNewlines)
                    .compactMap { Int32($0.trimmingCharacters(in: .whitespaces)) }
                    .filter { $0 > 0 && $0 != myPid }

                for pid in pids {
                    kill(pid, SIGTERM)
                }

                if !pids.isEmpty {
                    Thread.sleep(forTimeInterval: 0.2)
                    for pid in pids {
                        if kill(pid, 0) == 0 {
                            kill(pid, SIGKILL)
                        }
                    }
                }
            }
        } catch {
            print("Error cleaning up port 8080: \(error)")
        }
    }
}

let app = NSApplication.shared
let delegate = AppDelegate()
app.delegate = delegate
app.run()
