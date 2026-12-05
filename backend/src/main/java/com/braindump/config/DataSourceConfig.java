package com.braindump.config;

import java.nio.file.Path;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/**
 * Deux bases SQLite derrière un seul DataSource : la vraie base et la base de test (une copie de la vraie). Le reste de
 * l'application ne sait pas laquelle est active.
 */
@Configuration(proxyBeanMethods = false)
public class DataSourceConfig {

    public enum Mode {
        REAL,
        TEST
    }

    /** Aiguille chaque connexion vers la base du mode courant (la vraie base au démarrage). */
    public static class Routing extends AbstractRoutingDataSource {

        private final Path realDb;
        private final Path testDb;
        private volatile Mode mode = Mode.REAL;

        Routing(Path realDb, Path testDb) {
            this.realDb = realDb;
            this.testDb = testDb;
            setTargetDataSources(Map.of(Mode.REAL, sqlite(realDb), Mode.TEST, sqlite(testDb)));
            setDefaultTargetDataSource(sqlite(realDb));
        }

        public Mode mode() {
            return mode;
        }

        public void mode(Mode mode) {
            this.mode = mode;
        }

        public Path realDb() {
            return realDb;
        }

        public Path testDb() {
            return testDb;
        }

        @Override
        protected Object determineCurrentLookupKey() {
            return mode;
        }
    }

    @Bean
    @Primary
    Routing dataSource(@Value("${braindump.db}") String realDb, @Value("${braindump.test-db}") String testDb) {
        return new Routing(Path.of(realDb).toAbsolutePath(), Path.of(testDb).toAbsolutePath());
    }

    /**
     * Sans pool : une connexion par transaction, fermée ensuite (la base de test peut être supprimée et recopiée sans
     * connexion restée ouverte). WAL + délai d'attente : lectures de l'UI pendant les écritures du worker.
     */
    private static SQLiteDataSource sqlite(Path file) {
        var config = new SQLiteConfig();
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        config.setBusyTimeout(5_000);

        var dataSource = new SQLiteDataSource(config);
        dataSource.setUrl("jdbc:sqlite:" + file);
        return dataSource;
    }
}
