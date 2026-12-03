package com.agenda.config;

import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

/** DataSource qui aiguille chaque connexion vers la base du mode courant. */
public class RoutingDataSource extends AbstractRoutingDataSource {

    private final AppModeHolder modeHolder;

    public RoutingDataSource(AppModeHolder modeHolder) {
        this.modeHolder = modeHolder;
    }

    @Override
    protected Object determineCurrentLookupKey() {
        return modeHolder.get();
    }
}
