package com.agenda.assistant;

import java.util.Locale;
import java.util.Optional;

final class Enums {

    private Enums() {
    }

    /** Lecture tolérante d'une valeur produite par le LLM (casse, espaces, valeur inconnue → vide). */
    static <E extends Enum<E>> Optional<E> parse(Class<E> type, String value) {
        if (value == null || value.isBlank()) return Optional.empty();
        try {
            return Optional.of(Enum.valueOf(type, value.strip().toUpperCase(Locale.ROOT).replace(' ', '_')));
        } catch (IllegalArgumentException _) {
            return Optional.empty();
        }
    }
}
