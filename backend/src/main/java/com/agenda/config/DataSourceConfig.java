package com.agenda.config;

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
 * Le reste de l'application est agnostique du mode.
 */
@Configuration(proxyBeanMethods = false)
class DataSourceConfig {

    @Bean
    @Primary
    DataSource dataSource(AppModeHolder modeHolder,
                          @Value("${spring.datasource.url}") String productionUrl,
                          @Value("${agenda.sandbox.url}") String sandboxUrl) {
        var production = sqlite(productionUrl);
        var routing = new RoutingDataSource(modeHolder);
        routing.setTargetDataSources(Map.of(
                AppMode.PRODUCTION, production,
                AppMode.TEST_SANDBOX, sqlite(sandboxUrl)));
        routing.setDefaultTargetDataSource(production);
        return routing;
    }

    private static DataSource sqlite(String url) {
        return DataSourceBuilder.create()
                .type(HikariDataSource.class)
                .driverClassName("org.sqlite.JDBC")
                .url(url)
                .build();
    }
}
