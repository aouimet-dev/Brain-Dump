package com.agenda.assistant;

import com.agenda.assistant.Interpretation.Action;

import java.util.List;
import java.util.Optional;

/**
 * Sortie de la passe 2 : ce qu'il faut faire à UN projet (sortie JSON contrainte par {@link #SCHEMA}).
 *
 * <p>Chaque champ modifiable est tri-état ({@link Field}) : {@code UNCHANGED} (ne pas toucher), {@code SET}
 * (remplacer par {@code value}) ou {@code CLEAR} (effacer). Un {@code null} n'est donc jamais ambigu :
 * un champ absent ou illisible vaut {@code UNCHANGED}. Les alias s'ajoutent / se retirent par listes.
 *
 * <p>{@code DELETE} et {@code MERGE_INTO} ne sont jamais appliqués par {@link TopicUpdater} : ils deviennent
 * une {@link DestructiveRequest} à confirmer par l'utilisateur.
 */
record Operation(
        String kind,
        String mergeTarget,
        Field title,
        Field summary,
        Field nextStep,
        Field state,
        Field waitingOn,
        Field wakeUpDate,
        Field dueDate,
        Field priority,
        Field effort,
        List<String> addAliases,
        List<String> removeAliases) {

    enum Kind { UPDATE, COMPLETE, POSTPONE, REOPEN, RENAME, DELETE, MERGE_INTO }

    enum Mode { UNCHANGED, SET, CLEAR }

    /** Instruction sur un champ. {@code mode} reste une chaîne : le modèle est validé côté code, pas cru sur parole. */
    record Field(String mode, String value) {

        static final Field UNCHANGED = new Field("UNCHANGED", null);

        static Field set(String value) {
            return new Field("SET", value);
        }

        static Field clear() {
            return new Field("CLEAR", null);
        }

        Mode parsedMode() {
            return Enums.parse(Mode.class, mode).orElse(Mode.UNCHANGED);
        }

        boolean isClear() {
            return parsedMode() == Mode.CLEAR;
        }

        boolean isUnchanged() {
            return parsedMode() == Mode.UNCHANGED;
        }

        /** La valeur à poser : seulement si le mode est SET et que la valeur est lisible (non vide, pas « null »). */
        Optional<String> setValue() {
            if (parsedMode() != Mode.SET) return Optional.empty();
            return Optional.ofNullable(value).map(String::strip).filter(s -> !s.isEmpty() && !s.equalsIgnoreCase("null"));
        }
    }

    Operation {
        title = title == null ? Field.UNCHANGED : title;
        summary = summary == null ? Field.UNCHANGED : summary;
        nextStep = nextStep == null ? Field.UNCHANGED : nextStep;
        state = state == null ? Field.UNCHANGED : state;
        waitingOn = waitingOn == null ? Field.UNCHANGED : waitingOn;
        wakeUpDate = wakeUpDate == null ? Field.UNCHANGED : wakeUpDate;
        dueDate = dueDate == null ? Field.UNCHANGED : dueDate;
        priority = priority == null ? Field.UNCHANGED : priority;
        effort = effort == null ? Field.UNCHANGED : effort;
        addAliases = addAliases == null ? List.of() : addAliases.stream().filter(s -> s != null && !s.isBlank()).toList();
        removeAliases = removeAliases == null ? List.of() : removeAliases.stream().filter(s -> s != null && !s.isBlank()).toList();
    }

    Kind parsedKind() {
        return Enums.parse(Kind.class, kind).orElse(Kind.UPDATE);
    }

    /** DELETE / MERGE_INTO : jamais appliqués directement. */
    boolean destructive() {
        return parsedKind() == Kind.DELETE || parsedKind() == Kind.MERGE_INTO;
    }

    /** Vrai si au moins un champ est visé (SET ou CLEAR) ou si un alias change. */
    boolean hasChange() {
        return !addAliases.isEmpty() || !removeAliases.isEmpty() || fields().stream().anyMatch(f -> !f.isUnchanged());
    }

    /** Vrai si l'opération pose un nouveau contenu de travail (résumé, étape, attente, réveil), pas seulement des métadonnées. */
    boolean touchesWork() {
        return List.of(summary, nextStep, waitingOn, wakeUpDate).stream().anyMatch(f -> f.setValue().isPresent());
    }

    private List<Field> fields() {
        return List.of(title, summary, nextStep, state, waitingOn, wakeUpDate, dueDate, priority, effort);
    }

    /** Simple note : aucun champ ne change (l'extrait est conservé par l'appelant). */
    static Operation note() {
        return new Operation("UPDATE", null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** Conversion d'une action de l'ancien format (mode hors-ligne, prompt principal) en opération. */
    static Operation fromAction(Action action) {
        var kind = action.parsedKind() == Interpretation.Kind.NOTE ? Kind.UPDATE : Kind.valueOf(action.parsedKind().name());
        return new Operation(kind.name(), null, null, field(action.summary()), field(action.nextStep()),
                field(action.state()), field(action.waitingOn()), field(action.wakeUpDate()), field(action.dueDate()),
                field(action.priority()), field(action.effort()), null, null);
    }

    private static Field field(String value) {
        return value == null || value.isBlank() ? Field.UNCHANGED : Field.set(value);
    }

    private static String field(String enumValues, boolean enumerated) {
        var value = enumerated
                ? "{\"type\": [\"string\", \"null\"], \"enum\": [" + enumValues + ", null]}"
                : "{\"type\": [\"string\", \"null\"]}";
        return "{\"type\": \"object\", \"properties\": {"
                + "\"mode\": {\"type\": \"string\", \"enum\": [\"UNCHANGED\", \"SET\", \"CLEAR\"]}, "
                + "\"value\": " + value + "}, \"required\": [\"mode\", \"value\"]}";
    }

    static final String SCHEMA = """
            {
              "type": "object",
              "properties": {
                "kind": {"type": "string", "enum": ["UPDATE", "COMPLETE", "POSTPONE", "REOPEN", "RENAME", "DELETE", "MERGE_INTO"]},
                "mergeTarget": {"type": ["string", "null"]},
                "title": %s,
                "summary": %s,
                "nextStep": %s,
                "state": %s,
                "waitingOn": %s,
                "wakeUpDate": %s,
                "dueDate": %s,
                "priority": %s,
                "effort": %s,
                "addAliases": {"type": "array", "items": {"type": "string"}},
                "removeAliases": {"type": "array", "items": {"type": "string"}}
              },
              "required": ["kind", "mergeTarget", "title", "summary", "nextStep", "state", "waitingOn", "wakeUpDate",
                           "dueDate", "priority", "effort", "addAliases", "removeAliases"]
            }
            """.formatted(
            field("", false), field("", false), field("", false),
            field("\"ACTIONABLE\", \"WAITING_ON_OTHER\", \"SNOOZED\", \"DONE\"", true),
            field("", false), field("", false), field("", false),
            field("\"HIGH\", \"NORMAL\", \"LOW\"", true),
            field("\"QUICK_WIN\", \"DEEP_WORK\", \"UNKNOWN\"", true));
}
