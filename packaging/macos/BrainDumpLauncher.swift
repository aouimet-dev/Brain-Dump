// Lanceur macOS natif de Brain Dump.
//
// Exécutable principal du .app : processus Cocoa qui possède l'identité Dock / Cmd+Tab, affiche l'interface
// (http://localhost:8080) dans une NSWindow + WKWebView et supervise le JVM embarqué par jpackage.
//
// Compilation : swiftc -O -framework Cocoa -framework WebKit BrainDumpLauncher.swift -o "Brain Dump"
import Cocoa
import WebKit

/// Contenu de Contents/app/Brain Dump.cfg (généré par jpackage) utile au lancement du JVM.
struct LauncherConfig {
    let javaOptions: [String]
    let mainJar: String

    /// Lit les lignes `java-options=` de la section [JavaOptions] et `app.mainjar=` de [Application].
    init?(cfgPath: String, appDir: String) {
        guard let content = try? String(contentsOfFile: cfgPath, encoding: .utf8) else { return nil }
        var options: [String] = []
        var jar: String?
        var section = ""
        for rawLine in content.components(separatedBy: .newlines) {
            let line = rawLine.trimmingCharacters(in: .whitespaces)
            if line.hasPrefix("[") && line.hasSuffix("]") {
                section = line
            } else if section == "[JavaOptions]", line.hasPrefix("java-options=") {
                options.append(String(line.dropFirst("java-options=".count)))
            } else if section == "[Application]", line.hasPrefix("app.mainjar=") {
                jar = String(line.dropFirst("app.mainjar=".count))
            }
        }
        guard let mainJar = jar else { return nil }
        javaOptions = options.map { $0.replacingOccurrences(of: "$APPDIR", with: appDir) }
        self.mainJar = mainJar.replacingOccurrences(of: "$APPDIR", with: appDir)
    }
}

class AppDelegate: NSObject, NSApplicationDelegate {
    private let appName = "Brain Dump"
    private let targetURL = URL(string: "http://localhost:8080")!
    private let healthURL = URL(string: "http://localhost:8080/api/dashboard")!

    private var window: NSWindow!
    private var webView: WKWebView!
    /// JVM lancé par ce lanceur ; nil si un backend était déjà actif (on ne le touche alors pas).
    private var backendProcess: Process?

    // MARK: - Cycle de vie

    func applicationDidFinishLaunching(_ notification: Notification) {
        NSApp.setActivationPolicy(.regular)
        setupMenu()
        createWindow()
        startBackendAndLoad()
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        return true
    }

    func applicationWillTerminate(_ notification: Notification) {
        stopBackend()
    }

    // MARK: - Fenêtre

    private func createWindow() {
        let windowSize = NSSize(width: 1260, height: 880)
        window = NSWindow(
            contentRect: NSRect(origin: .zero, size: windowSize),
            styleMask: [.titled, .closable, .miniaturizable, .resizable],
            backing: .buffered,
            defer: false
        )
        window.title = appName
        window.minSize = NSSize(width: 850, height: 600)
        window.backgroundColor = NSColor(red: 0.05, green: 0.07, blue: 0.09, alpha: 1.0)
        window.center()
        // Après center() : une taille/position mémorisée d'une session précédente est restaurée et prime.
        window.setFrameAutosaveName("BrainDumpMainWindow")

        webView = WKWebView(frame: window.contentView!.bounds, configuration: WKWebViewConfiguration())
        webView.autoresizingMask = [.width, .height]
        webView.setValue(false, forKey: "drawsBackground")
        window.contentView?.addSubview(webView)

        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
    }

    private func showPage(title: String, message: String, color: String, spinner: Bool) {
        let html = """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="utf-8">
            <style>
                body {
                    margin: 0; height: 100vh;
                    display: flex; flex-direction: column; justify-content: center; align-items: center;
                    background-color: #0d1117; color: #e6edf3;
                    font-family: -apple-system, BlinkMacSystemFont, sans-serif;
                    text-align: center;
                }
                .spinner {
                    display: \(spinner ? "block" : "none");
                    width: 48px; height: 48px; margin-bottom: 20px;
                    border: 4px solid #30363d; border-top-color: #6366f1; border-radius: 50%;
                    animation: spin 0.8s linear infinite;
                }
                @keyframes spin { to { transform: rotate(360deg); } }
                h2 { font-size: 20px; margin: 0 0 8px 0; font-weight: 600; color: \(color); }
                p { font-size: 14px; color: #8b949e; margin: 0; max-width: 520px; }
            </style>
        </head>
        <body>
            <div class="spinner"></div>
            <h2>\(title)</h2>
            <p>\(message)</p>
        </body>
        </html>
        """
        webView.loadHTMLString(html, baseURL: nil)
    }

    // MARK: - Backend

    private func startBackendAndLoad() {
        showPage(title: "Démarrage de Brain Dump…", message: "Initialisation de Spring Boot et de SQLite",
                 color: "#e6edf3", spinner: true)

        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            guard let self = self else { return }

            // Un backend déjà sain (autre instance, lancement manuel) est réutilisé, jamais relancé ni tué.
            var failure: String?
            if !self.isBackendHealthy() {
                failure = self.launchBackend()
            }

            var ready = false
            if failure == nil {
                for _ in 0..<60 {
                    if self.isBackendHealthy() {
                        ready = true
                        break
                    }
                    Thread.sleep(forTimeInterval: 0.5)
                }
            }

            DispatchQueue.main.async {
                if ready {
                    self.webView.load(URLRequest(url: self.targetURL))
                } else {
                    self.showPage(
                        title: "Erreur de démarrage",
                        message: (failure ?? "Le backend n'a pas pu démarrer dans les temps.")
                            + " Consultez ~/Library/Application Support/Brain Dump/logs/app.log",
                        color: "#f87171", spinner: false)
                }
            }
        }
    }

    private func isBackendHealthy() -> Bool {
        var request = URLRequest(url: healthURL)
        request.timeoutInterval = 1.0
        let semaphore = DispatchSemaphore(value: 0)
        var healthy = false

        URLSession.shared.dataTask(with: request) { _, response, _ in
            healthy = (response as? HTTPURLResponse)?.statusCode == 200
            semaphore.signal()
        }.resume()
        _ = semaphore.wait(timeout: .now() + 1.2)
        return healthy
    }

    /// Lance le JVM embarqué avec les options du .cfg jpackage. Retourne un message d'erreur en cas d'échec.
    private func launchBackend() -> String? {
        let contents = (Bundle.main.bundlePath as NSString).appendingPathComponent("Contents")
        let appDir = (contents as NSString).appendingPathComponent("app")
        let java = (contents as NSString).appendingPathComponent("runtime/Contents/Home/bin/java")
        let cfgPath = (appDir as NSString).appendingPathComponent("\(appName).cfg")

        guard FileManager.default.isExecutableFile(atPath: java) else {
            return "Java embarqué introuvable (\(java))."
        }
        guard let config = LauncherConfig(cfgPath: cfgPath, appDir: appDir) else {
            return "Configuration illisible (\(cfgPath))."
        }

        // La sortie du JVM est ajoutée à ~/Library/Application Support/Brain Dump/logs/app.log (dossier standard, voir AppPaths).
        let logDir = (NSHomeDirectory() as NSString).appendingPathComponent("Library/Application Support/\(appName)/logs")
        let logPath = (logDir as NSString).appendingPathComponent("app.log")
        try? FileManager.default.createDirectory(atPath: logDir, withIntermediateDirectories: true)
        if !FileManager.default.fileExists(atPath: logPath) {
            FileManager.default.createFile(atPath: logPath, contents: nil)
        }
        let logHandle = FileHandle(forWritingAtPath: logPath)
        _ = try? logHandle?.seekToEnd()

        let process = Process()
        process.executableURL = URL(fileURLWithPath: java)
        // -Dbraindump.window=native : indique au backend que cette fenêtre native existe (pas de navigateur à ouvrir).
        process.arguments = config.javaOptions + ["-Dbraindump.window=native", "-jar", config.mainJar]
        if let logHandle = logHandle {
            process.standardOutput = logHandle
            process.standardError = logHandle
        }

        do {
            try process.run()
            backendProcess = process
            return nil
        } catch {
            return "Impossible de lancer le JVM : \(error.localizedDescription)"
        }
    }

    /// Arrête uniquement le JVM lancé par ce lanceur : SIGTERM, attente courte, SIGKILL en dernier recours.
    private func stopBackend() {
        guard let process = backendProcess, process.isRunning else { return }
        process.terminate()

        let deadline = Date().addingTimeInterval(5)
        while process.isRunning && Date() < deadline {
            Thread.sleep(forTimeInterval: 0.1)
        }
        if process.isRunning {
            kill(process.processIdentifier, SIGKILL)
        }
        backendProcess = nil
    }

    // MARK: - Menus

    private func setupMenu() {
        let mainMenu = NSMenu()

        // Menu de l'application
        let appMenu = NSMenu()
        appMenu.addItem(withTitle: "À propos de \(appName)", action: #selector(NSApplication.orderFrontStandardAboutPanel(_:)), keyEquivalent: "")
        appMenu.addItem(.separator())
        appMenu.addItem(withTitle: "Masquer \(appName)", action: #selector(NSApplication.hide(_:)), keyEquivalent: "h")
        let hideOthersItem = NSMenuItem(title: "Masquer les autres", action: #selector(NSApplication.hideOtherApplications(_:)), keyEquivalent: "h")
        hideOthersItem.keyEquivalentModifierMask = [.command, .option]
        appMenu.addItem(hideOthersItem)
        appMenu.addItem(withTitle: "Tout afficher", action: #selector(NSApplication.unhideAllApplications(_:)), keyEquivalent: "")
        appMenu.addItem(.separator())
        appMenu.addItem(withTitle: "Quitter \(appName)", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q")
        addSubmenu(appMenu, to: mainMenu)

        // Édition : indispensable pour couper/copier/coller dans la WebView
        let editMenu = NSMenu(title: "Édition")
        editMenu.addItem(withTitle: "Annuler", action: Selector(("undo:")), keyEquivalent: "z")
        let redoItem = NSMenuItem(title: "Rétablir", action: Selector(("redo:")), keyEquivalent: "z")
        redoItem.keyEquivalentModifierMask = [.command, .shift]
        editMenu.addItem(redoItem)
        editMenu.addItem(.separator())
        editMenu.addItem(withTitle: "Couper", action: #selector(NSText.cut(_:)), keyEquivalent: "x")
        editMenu.addItem(withTitle: "Copier", action: #selector(NSText.copy(_:)), keyEquivalent: "c")
        editMenu.addItem(withTitle: "Coller", action: #selector(NSText.paste(_:)), keyEquivalent: "v")
        editMenu.addItem(withTitle: "Tout sélectionner", action: #selector(NSText.selectAll(_:)), keyEquivalent: "a")
        addSubmenu(editMenu, to: mainMenu)

        let viewMenu = NSMenu(title: "Présentation")
        viewMenu.addItem(withTitle: "Actualiser la page", action: #selector(reloadPage), keyEquivalent: "r")
        addSubmenu(viewMenu, to: mainMenu)

        let windowMenu = NSMenu(title: "Fenêtre")
        windowMenu.addItem(withTitle: "Placer dans le Dock", action: #selector(NSWindow.miniaturize(_:)), keyEquivalent: "m")
        windowMenu.addItem(withTitle: "Agrandir", action: #selector(NSWindow.zoom(_:)), keyEquivalent: "")
        addSubmenu(windowMenu, to: mainMenu)
        NSApp.windowsMenu = windowMenu

        NSApp.mainMenu = mainMenu
    }

    private func addSubmenu(_ submenu: NSMenu, to menu: NSMenu) {
        let item = NSMenuItem()
        item.submenu = submenu
        menu.addItem(item)
    }

    @objc private func reloadPage() {
        webView.reload()
    }
}

let app = NSApplication.shared
let delegate = AppDelegate()
app.delegate = delegate
app.run()
