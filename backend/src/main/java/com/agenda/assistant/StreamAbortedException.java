package com.agenda.assistant;

/** Le destinataire du flux est parti (déconnexion, délai dépassé) : inutile de continuer à produire des événements. */
public class StreamAbortedException extends RuntimeException {

    public StreamAbortedException(String message, Throwable cause) {
        super(message, cause);
    }

    public StreamAbortedException(String message) {
        super(message);
    }
}
