package com.agenda.config;

import org.springframework.stereotype.Component;

/**
 * Mode courant, en mémoire (PRODUCTION au démarrage). Lu par {@link RoutingDataSource}
 * à chaque obtention de connexion : un changement s'applique à la transaction suivante.
 */
@Component
public class AppModeHolder {

    private volatile AppMode mode = AppMode.PRODUCTION;

    public AppMode get() {
        return mode;
    }

    public void set(AppMode mode) {
        this.mode = mode;
    }
}
