package com.braindump.config;

import java.time.Clock;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class AppConfig {

    @Bean
    Clock clock() {
        return Clock.systemDefaultZone();
    }

    /** Le worker unique : triage, réflexion et changement de mode s'y exécutent l'un après l'autre. */
    @Bean(destroyMethod = "shutdownNow")
    ScheduledExecutorService worker() {
        return Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("braindump-worker").daemon().factory());
    }
}
