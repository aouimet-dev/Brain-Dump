package com.agenda.desktop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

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
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Mode application de bureau (profil {@code desktop}, activé par le lanceur jpackage) :
 * démarre Ollama au besoin, ouvre l'interface dans une fenêtre dédiée (Edge/Chrome en mode « app »)
 * et arrête le serveur quand la fenêtre est fermée.
 * <p>
 * Sur macOS, le lanceur natif possède la fenêtre et passe {@code -Dagenda.window=native} : ni navigateur ni
 * arrêt sur fermeture de fenêtre ici, le lanceur envoie SIGTERM au JVM (arrêt gracieux de Spring).
 */
@Component
@ConditionalOnProperty(name = "agenda.desktop", havingValue = "true")
public class DesktopLauncher implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(DesktopLauncher.class);
    private static final Path HOME = Path.of(System.getProperty("user.home"));
    private static final String OS = System.getProperty("os.name").toLowerCase(Locale.ROOT);

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        var env = event.getApplicationContext().getEnvironment();
        startOllamaIfNeeded(env.getProperty("agenda.ollama.base-url", "http://localhost:11434"));
        if (nativeWindow()) return;

        var url = "http://localhost:" + env.getProperty("local.server.port", "8080");
        openWindow(url).ifPresentOrElse(
                window -> window.onExit().thenRun(() -> {
                    log.info("Fenêtre fermée : arrêt de l'application");
                    System.exit(SpringApplication.exit(event.getApplicationContext()));
                }),
                () -> browse(url));
    }

    /**
     * Instance unique : si l'application tourne déjà, on rouvre simplement sa fenêtre.
     *
     * @return vrai si une instance existante a été trouvée (le démarrage doit alors s'arrêter)
     */
    public static boolean focusRunningInstance(String[] args) {
        if (Arrays.stream(args).noneMatch(a -> a.contains("desktop"))
                && !"desktop".equals(System.getProperty("spring.profiles.active"))) {
            return false;
        }
        var url = "http://localhost:" + System.getProperty("server.port", Optional.ofNullable(System.getenv("AGENDA_PORT")).orElse("8080"));
        if (!responds(url + "/api/settings/mode")) return false;
        if (nativeWindow()) {
            log.info("Agenda Copilot tourne déjà : fenêtre gérée par le lanceur natif");
            return true;
        }
        log.info("Agenda Copilot tourne déjà : ouverture de la fenêtre");
        openWindow(url).ifPresentOrElse(_ -> { }, () -> browse(url));
        return true;
    }

    /** Vrai quand le lanceur natif (macOS) possède la fenêtre : aucun navigateur à ouvrir ni à surveiller. */
    private static boolean nativeWindow() {
        return "native".equals(System.getProperty("agenda.window"));
    }

    private static Optional<Process> openWindow(String url) {
        return browserCandidates().filter(Files::isExecutable).findFirst().flatMap(browser -> {
            try {
                return Optional.of(new ProcessBuilder(
                        browser.toString(),
                        "--app=" + url,
                        "--user-data-dir=" + HOME.resolve(".agenda-copilot").resolve("window"),
                        "--window-size=1280,860",
                        "--no-first-run",
                        "--no-default-browser-check").start());
            } catch (IOException e) {
                log.warn("Impossible d'ouvrir {} : {}", browser, e.getMessage());
                return Optional.empty();
            }
        });
    }

    private static Stream<Path> browserCandidates() {
        if (OS.contains("win")) {
            var roots = Stream.of(System.getenv("ProgramFiles(x86)"), System.getenv("ProgramFiles"), System.getenv("LOCALAPPDATA"))
                    .filter(r -> r != null).map(Path::of).toList();
            return Stream.of("Microsoft/Edge/Application/msedge.exe", "Google/Chrome/Application/chrome.exe")
                    .flatMap(exe -> roots.stream().map(r -> r.resolve(exe)));
        }
        if (OS.contains("mac")) {
            return Stream.of("Google Chrome", "Microsoft Edge", "Brave Browser")
                    .map(app -> Path.of("/Applications", app + ".app", "Contents", "MacOS", app));
        }
        return Stream.of("/usr/bin/google-chrome", "/usr/bin/chromium", "/usr/bin/microsoft-edge").map(Path::of);
    }

    private static void browse(String url) {
        try {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI.create(url));
        } catch (IOException | UnsupportedOperationException e) {
            log.warn("Ouvre {} dans ton navigateur ({})", url, e.getMessage());
        }
    }

    private static void startOllamaIfNeeded(String baseUrl) {
        if (responds(baseUrl + "/api/version")) return;
        var candidates = Stream.of(
                Optional.ofNullable(System.getenv("LOCALAPPDATA")).map(d -> Path.of(d, "Programs", "Ollama", "ollama.exe")),
                Optional.of(Path.of("/usr/local/bin/ollama")),
                Optional.of(Path.of("/opt/homebrew/bin/ollama")),
                Optional.of(Path.of("/Applications/Ollama.app/Contents/Resources/ollama"))).flatMap(Optional::stream);
        candidates.filter(Files::isExecutable).findFirst().ifPresentOrElse(ollama -> {
            try {
                new ProcessBuilder(List.of(ollama.toString(), "serve")).redirectErrorStream(true)
                        .redirectOutput(HOME.resolve(".agenda-copilot").resolve("ollama.log").toFile()).start();
                log.info("Ollama démarré ({})", ollama);
            } catch (IOException e) {
                log.warn("Impossible de démarrer Ollama : {}", e.getMessage());
            }
        }, () -> log.warn("Ollama introuvable : l'agent fonctionnera en mode simplifié"));
    }

    private static boolean responds(String url) {
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(800)).build()) {
            var response = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(2)).build(),
                    HttpResponse.BodyHandlers.discarding());
            return response.statusCode() < 500;
        } catch (IOException | InterruptedException _) {
            return false;
        }
    }
}
