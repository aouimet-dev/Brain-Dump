package com.agenda.config;

import com.agenda.model.AppMode;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;
import java.util.Map;

/**
 * Deux bases SQLite (réelle / sandbox) derrière un unique DataSource de routage.
 * Le schéma de la base réelle est géré par Hibernate (ddl-auto=update) ; celui de la sandbox
 * est créé à la demande par {@code SettingsService}.
 */
@Configuration
public class DataSourceConfig {

    @Bean
    @Primary
    public DataSource dataSource(
            AppModeHolder modeHolder,
            @Value("${spring.datasource.url}") String productionUrl,
            @Value("${agenda.sandbox.url}") String sandboxUrl) {

        DataSource production = build(productionUrl);
        RoutingDataSource routing = new RoutingDataSource(modeHolder);
        routing.setTargetDataSources(Map.of(
                AppMode.PRODUCTION, production,
                AppMode.TEST_SANDBOX, build(sandboxUrl)));
        routing.setDefaultTargetDataSource(production);
        return routing;
    }

    private DataSource build(String url) {
        return DataSourceBuilder.create()
                .type(HikariDataSource.class)
                .driverClassName("org.sqlite.JDBC")
                .url(url)
                .build();
    }
}
