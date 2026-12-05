package com.braindump.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Sortie du triage. {@code null} = inchangé. {@code source} = numéro du dump (1, 2…) d'où vient le changement. Le
 * schéma est écrit à la main : les champs facultatifs acceptent {@code null} (sinon le modèle inventerait une valeur).
 */
public record Triage(List<Change> changes) {

    public Triage {
        changes = changes == null
                ? List.of()
                : changes.stream().filter(c -> c != null && c.action() != null).toList();
    }

    public enum Action {
        CREATE,
        UPDATE,
        COMPLETE
    }

    public enum State {
        TODO,
        WAITING
    }

    public record Change(
            Integer source,
            Action action,
            Long taskId,
            String title,
            String category,
            String note,
            State status,
            Boolean quick,
            LocalDate dueDate,
            String waitingOn,
            LocalDate wakeUpDate) {}

    public static final String SCHEMA = """
            {
              "type": "object",
              "properties": {
                "changes": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "properties": {
                      "source":     {"type": "integer"},
                      "action":     {"type": "string", "enum": ["CREATE", "UPDATE", "COMPLETE"]},
                      "taskId":     {"type": ["integer", "null"]},
                      "title":      {"type": ["string", "null"]},
                      "category":   {"type": ["string", "null"]},
                      "note":       {"type": ["string", "null"]},
                      "status":     {"type": ["string", "null"], "enum": ["TODO", "WAITING", null]},
                      "quick":      {"type": ["boolean", "null"]},
                      "dueDate":    {"type": ["string", "null"]},
                      "waitingOn":  {"type": ["string", "null"]},
                      "wakeUpDate": {"type": ["string", "null"]}
                    },
                    "required": ["source", "action", "taskId", "title", "category", "note", "status", "quick",
                                 "dueDate", "waitingOn", "wakeUpDate"]
                  }
                }
              },
              "required": ["changes"]
            }
            """;
}
