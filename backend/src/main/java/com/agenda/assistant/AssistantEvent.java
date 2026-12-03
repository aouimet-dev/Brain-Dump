package com.agenda.assistant;

/**
 * Ce que l'agent annonce pendant qu'il travaille (flux SSE de {@code POST /api/assistant/messages/stream}).
 * {@link #name()} est le nom de l'événement SSE ; {@link #payload()} est sérialisé en JSON dans {@code data:}.
 *
 * <p>Ordre : {@code step}* (progression), puis pour une réponse générée {@code thinking}* (réflexion, facultative)
 * et {@code token}*, enfin {@code done} ou {@code error} (toujours le dernier).
 */
public sealed interface AssistantEvent {

    String name();

    Object payload();

    /** Une étape de progression lisible (« Je cherche les projets… »). */
    record Step(String text) implements AssistantEvent {
        public String name() { return "step"; }
        public Object payload() { return this; }
    }

    /** Un fragment de la réflexion du modèle (jamais persisté). */
    record Thinking(String text) implements AssistantEvent {
        public String name() { return "thinking"; }
        public Object payload() { return this; }
    }

    /** Un fragment de la réponse, à ajouter au texte déjà reçu. */
    record Token(String text) implements AssistantEvent {
        public String name() { return "token"; }
        public Object payload() { return this; }
    }

    /** Fin normale : les messages persistés et le tableau de bord à jour ({@link AssistantTurn}). */
    record Done(AssistantTurn turn) implements AssistantEvent {
        public String name() { return "done"; }
        public Object payload() { return turn; }
    }

    /** Fin en erreur : rien d'autre ne suit. */
    record Error(String message) implements AssistantEvent {
        public String name() { return "error"; }
        public Object payload() { return this; }
    }
}
