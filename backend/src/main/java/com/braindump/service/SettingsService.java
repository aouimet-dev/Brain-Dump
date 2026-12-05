package com.braindump.service;

import com.braindump.config.DataSourceConfig.Mode;
import com.braindump.config.DataSourceConfig.Routing;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Mode test « en direct » : la base de test est une COPIE de la vraie base. On teste modèles, prompts et dumps avec ses
 * vraies tâches ; rien n'est jamais écrit dans la vraie base pendant ce temps. Toujours appelé via
 * {@link DumpService#exclusive} (pipeline à l'arrêt).
 */
@Service
public class SettingsService {

    private static final Logger log = LoggerFactory.getLogger(SettingsService.class);

    private final Routing dataSource;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    private volatile LocalDateTime testCopiedAt;

    SettingsService(Routing dataSource, JdbcTemplate jdbc, Clock clock) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Mode mode() {
        return dataSource.mode();
    }

    public LocalDateTime testCopiedAt() {
        return dataSource.mode() == Mode.TEST ? testCopiedAt : null;
    }

    public void switchTo(Mode target) {
        if (target == dataSource.mode()) {
            return;
        }

        if (target == Mode.TEST) {
            copyRealDatabase();
        }
        dataSource.mode(target);
        log.info("Mode {}", target == Mode.TEST ? "test (copie de la vraie base)" : "réel");
    }

    /** Refait la copie de la vraie base (mode test seulement). */
    public void resetTest() {
        if (dataSource.mode() != Mode.TEST) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Réservé au mode test");
        }

        dataSource.mode(Mode.REAL);
        try {
            copyRealDatabase();
        } finally {
            dataSource.mode(Mode.TEST);
        }
    }

    /** {@code VACUUM INTO} : copie cohérente de la vraie base (WAL compris), lue sur une connexion à la vraie base. */
    private void copyRealDatabase() {
        if (dataSource.mode() != Mode.REAL) {
            throw new IllegalStateException("La copie se lit depuis la vraie base");
        }

        var target = dataSource.testDb();
        try {
            for (var suffix : new String[] {"", "-wal", "-shm"}) {
                Files.deleteIfExists(Path.of(target + suffix));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Impossible de remplacer la base de test", e);
        }

        var escapedTarget = target.toString().replace("'", "''");
        jdbc.execute("VACUUM INTO '" + escapedTarget + "'");
        testCopiedAt = LocalDateTime.now(clock);
    }
}
