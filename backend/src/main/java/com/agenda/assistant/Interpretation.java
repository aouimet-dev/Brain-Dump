package com.agenda.assistant;

import java.util.List;

/**
 * Ancien format « tout en un » (sortie JSON contrainte par {@link #SCHEMA}). Il ne sert plus que de repli : le prompt
 * principal quand la passe 1 voit une question ou aucun projet, et le mode hors-ligne ({@link OfflineInterpreter}).
 * Le pipeline normal passe par {@link Extraction} (passe 1) puis {@link Operation} (passe 2).
 */
record Interpretation(String reply, List<Action> actions) {

    Interpretation {
        actions = actions == null ? List.of() : actions.stream().filter(a -> a != null).toList();
        reply = reply == null ? "" : reply.strip();
    }

    enum Kind { NOTE, COMPLETE, POSTPONE }

    /** Une action sur UN projet. Les champs restent des chaînes : le modèle est validé côté code, pas cru sur parole. */
    record Action(
            String kind,
            String project,
            Long topicId,
            String excerpt,
            String state,
            String waitingOn,
            String wakeUpDate,
            String dueDate,
            String priority,
            String effort,
            String summary,
            String nextStep) {

        Kind parsedKind() {
            return Enums.parse(Kind.class, kind).orElse(Kind.NOTE);
        }

        static Action note(String project, Long topicId, String excerpt) {
            return new Action("NOTE", project, topicId, excerpt, null, null, null, null, null, null, null, null);
        }

        Action withState(String newState) {
            return new Action(kind, project, topicId, excerpt, newState, waitingOn, wakeUpDate, dueDate, priority,
                    effort, summary, nextStep);
        }

        Action withKind(Kind newKind) {
            return new Action(newKind.name(), project, topicId, excerpt, state, waitingOn, wakeUpDate, dueDate,
                    priority, effort, summary, nextStep);
        }
    }

    static final String SCHEMA = """
            {
              "type": "object",
              "properties": {
                "reply": {"type": "string"},
                "actions": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "properties": {
                      "kind": {"type": "string", "enum": ["NOTE", "COMPLETE", "POSTPONE"]},
                      "project": {"type": "string"},
                      "topicId": {"type": ["integer", "null"]},
                      "excerpt": {"type": "string"},
                      "state": {"type": ["string", "null"], "enum": ["ACTIONABLE", "WAITING_ON_OTHER", null]},
                      "waitingOn": {"type": ["string", "null"]},
                      "wakeUpDate": {"type": ["string", "null"]},
                      "dueDate": {"type": ["string", "null"]},
                      "priority": {"type": ["string", "null"], "enum": ["HIGH", "NORMAL", "LOW", null]},
                      "effort": {"type": ["string", "null"], "enum": ["QUICK_WIN", "DEEP_WORK", null]},
                      "summary": {"type": ["string", "null"]},
                      "nextStep": {"type": ["string", "null"]}
                    },
                    "required": ["kind", "project", "topicId", "excerpt", "state", "waitingOn", "wakeUpDate",
                                 "dueDate", "priority", "effort", "summary", "nextStep"]
                  }
                }
              },
              "required": ["reply", "actions"]
            }
            """;
}
