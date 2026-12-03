package com.agenda.model;

/** Mode d'exécution de l'application : détermine la base SQLite active. */
public enum AppMode {
    /** Base réelle : ~/.agenda-copilot/agenda.db */
    PRODUCTION,
    /** Base de démonstration jetable : ~/.agenda-copilot/agenda-sandbox.db */
    TEST_SANDBOX
}
