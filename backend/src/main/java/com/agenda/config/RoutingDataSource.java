package com.agenda.config;

import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

/** Aiguille chaque connexion vers la base du mode courant. */
class RoutingDataSource extends AbstractRoutingDataSource {

    private final AppModeHolder modeHolder;

    RoutingDataSource(AppModeHolder modeHolder) {
        this.modeHolder = modeHolder;
    }

    @Override
    protected Object determineCurrentLookupKey() {
        return modeHolder.get();
    }
}
