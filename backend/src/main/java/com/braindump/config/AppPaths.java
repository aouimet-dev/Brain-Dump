package com.braindump.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

/**
 * Dossier de données standard de l'OS (base, journaux, réglages). Initialisé par {@code main} avant Spring : la
 * propriété système {@code braindump.home} est ensuite utilisée par les fichiers {@code .yml}.
 */
public final class AppPaths {

    public static final String APP_NAME = "Brain Dump";
    public static final String HOME_PROPERTY = "braindump.home";
    /** Vrai si la base réelle n'existait pas encore à ce démarrage (déclenche l'import de l'ancienne app). */
    public static final String FRESH_PROPERTY = "braindump.fresh";

    private AppPaths() {}

    /** {@code BRAINDUMP_HOME} si défini, sinon le dossier standard de l'OS. */
    public static Path home() {
        var configured = Optional.ofNullable(System.getProperty(HOME_PROPERTY))
                .or(() -> Optional.ofNullable(System.getenv("BRAINDUMP_HOME")));

        if (configured.isPresent()) {
            return Path.of(configured.get());
        }

        var os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        var userHome = Path.of(System.getProperty("user.home"));

        if (os.contains("mac")) {
            return userHome.resolve("Library/Application Support").resolve(APP_NAME);
        }

        if (os.contains("win")) {
            return Optional.ofNullable(System.getenv("LOCALAPPDATA"))
                    .map(Path::of)
                    .orElse(userHome.resolve("AppData/Local"))
                    .resolve(APP_NAME);
        }

        return Optional.ofNullable(System.getenv("XDG_DATA_HOME"))
                .map(Path::of)
                .orElse(userHome.resolve(".local/share"))
                .resolve("brain-dump");
    }

    /** Crée le dossier (SQLite ne crée pas les dossiers parents) et publie les propriétés système. */
    public static Path init() throws IOException {
        var home = home();
        Files.createDirectories(home.resolve("logs"));

        var fresh = !Files.exists(home.resolve("braindump.db"));
        System.setProperty(HOME_PROPERTY, home.toString());
        System.setProperty(FRESH_PROPERTY, String.valueOf(fresh));
        return home;
    }
}
