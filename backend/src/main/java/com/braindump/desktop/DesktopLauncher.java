package com.braindump.desktop;

import com.braindump.config.AppPaths;
import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

/**
 * Mode application de bureau (profil {@code desktop}, activé par le lanceur jpackage) : démarre Ollama au besoin, ouvre
 * l'interface dans une fenêtre dédiée (Edge/Chrome en mode « app ») et arrête le serveur quand la fenêtre est fermée.
 *
 * <p>Sur macOS, le lanceur natif possède la fenêtre et passe {@code -Dbraindump.window=native} : ni navigateur ni arrêt
 * sur fermeture de fenêtre ici, le lanceur envoie SIGTERM au JVM (arrêt gracieux de Spring).
 */
@Component
@ConditionalOnProperty(name = "braindump.desktop", havingValue = "true")
public class DesktopLauncher implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(DesktopLauncher.class);
    private static final String OS = System.getProperty("os.name").toLowerCase(Locale.ROOT);

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        var context = event.getApplicationContext();
        var env = context.getEnvironment();

        startOllamaIfNeeded(env.getProperty("spring.ai.ollama.base-url", "http://localhost:11434"));
        if (nativeWindow()) {
            return;
        }

        var url = "http://localhost:" + env.getProperty("local.server.port", "8080");
        var window = openWindow(url);
        if (window.isEmpty()) {
            browse(url);
            return;
        }

        window.get().onExit().thenRun(() -> {
            log.info("Fenêtre fermée : arrêt de l'application");
            System.exit(SpringApplication.exit(context));
        });
    }

    /**
     * Instance unique : si l'application tourne déjà, on rouvre simplement sa fenêtre.
     *
     * @return vrai si une instance existante a été trouvée (le démarrage doit alors s'arrêter)
     */
    public static boolean focusRunningInstance(String[] args) {
        boolean desktopArg = Arrays.stream(args).anyMatch(a -> a.contains("desktop"));
        boolean desktopProfile = "desktop".equals(System.getProperty("spring.profiles.active"));
        if (!desktopArg && !desktopProfile) {
            return false;
        }

        var defaultPort = Optional.ofNullable(System.getenv("BRAINDUMP_PORT")).orElse("8080");
        var port = System.getProperty("server.port", defaultPort);
        var url = "http://localhost:" + port;

        if (!responds(url + "/api/settings/mode")) {
            return false;
        }

        if (nativeWindow()) {
            log.info("Brain Dump tourne déjà : fenêtre gérée par le lanceur natif");
            return true;
        }

        log.info("Brain Dump tourne déjà : ouverture de la fenêtre");
        if (openWindow(url).isEmpty()) {
            browse(url);
        }
        return true;
    }

    /** Vrai quand le lanceur natif (macOS) possède la fenêtre : aucun navigateur à ouvrir ni à surveiller. */
    private static boolean nativeWindow() {
        return "native".equals(System.getProperty("braindump.window"));
    }

    private static Optional<Process> openWindow(String url) {
        var browser = browserCandidates().filter(Files::isExecutable).findFirst();
        if (browser.isEmpty()) {
            return Optional.empty();
        }

        var command = List.of(
                browser.get().toString(),
                "--app=" + url,
                "--user-data-dir=" + AppPaths.home().resolve("window"),
                "--window-size=1280,860",
                "--no-first-run",
                "--no-default-browser-check");
        try {
            return Optional.of(new ProcessBuilder(command).start());
        } catch (IOException e) {
            log.warn("Impossible d'ouvrir {} : {}", browser.get(), e.getMessage());
            return Optional.empty();
        }
    }

    private static Stream<Path> browserCandidates() {
        if (OS.contains("win")) {
            var roots = Stream.of(
                            System.getenv("ProgramFiles(x86)"),
                            System.getenv("ProgramFiles"),
                            System.getenv("LOCALAPPDATA"))
                    .filter(Objects::nonNull)
                    .map(Path::of)
                    .toList();
            var executables =
                    Stream.of("Microsoft/Edge/Application/msedge.exe", "Google/Chrome/Application/chrome.exe");
            return executables.flatMap(exe -> roots.stream().map(root -> root.resolve(exe)));
        }

        if (OS.contains("mac")) {
            return Stream.of("Google Chrome", "Microsoft Edge", "Brave Browser")
                    .map(app -> Path.of("/Applications", app + ".app", "Contents", "MacOS", app));
        }

        return Stream.of("/usr/bin/google-chrome", "/usr/bin/chromium", "/usr/bin/microsoft-edge")
                .map(Path::of);
    }

    private static void browse(String url) {
        try {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(URI.create(url));
            }
        } catch (IOException | UnsupportedOperationException e) {
            log.warn("Ouvre {} dans ton navigateur ({})", url, e.getMessage());
        }
    }

    private static void startOllamaIfNeeded(String baseUrl) {
        if (responds(baseUrl + "/api/version")) {
            return;
        }

        var ollama = ollamaCandidates().filter(Files::isExecutable).findFirst();
        if (ollama.isEmpty()) {
            log.warn("Ollama introuvable : les dumps resteront en attente jusqu'à son démarrage");
            return;
        }

        var logFile = AppPaths.home().resolve("logs").resolve("ollama.log").toFile();
        try {
            new ProcessBuilder(List.of(ollama.get().toString(), "serve"))
                    .redirectErrorStream(true)
                    .redirectOutput(logFile)
                    .start();
            log.info("Ollama démarré ({})", ollama.get());
        } catch (IOException e) {
            log.warn("Impossible de démarrer Ollama : {}", e.getMessage());
        }
    }

    /** Emplacements d'installation habituels d'Ollama : Windows, puis Linux / Homebrew / macOS. */
    private static Stream<Path> ollamaCandidates() {
        var windows = Optional.ofNullable(System.getenv("LOCALAPPDATA"))
                .map(dir -> Path.of(dir, "Programs", "Ollama", "ollama.exe"));
        var others = Stream.of(
                        "/usr/local/bin/ollama",
                        "/opt/homebrew/bin/ollama",
                        "/Applications/Ollama.app/Contents/Resources/ollama")
                .map(Path::of);
        return Stream.concat(windows.stream(), others);
    }

    private static boolean responds(String url) {
        var request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(2))
                .build();
        try (var http =
                HttpClient.newBuilder().connectTimeout(Duration.ofMillis(800)).build()) {
            var response = http.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode() < 500;
        } catch (IOException | InterruptedException _) {
            return false;
        }
    }
}
