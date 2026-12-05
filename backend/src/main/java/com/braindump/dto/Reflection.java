package com.braindump.dto;

import java.util.List;

/**
 * Sortie de la réflexion. {@code analysis} vient en premier : même sans mode « thinking », le modèle raisonne avant de
 * choisir. {@code summaries} condense les notes de chaque tâche (la mémoire à long terme).
 */
public record Reflection(String analysis, List<Summary> summaries, Long nextTaskId, String why, List<String> insights) {

    public Reflection {
        summaries = summaries == null
                ? List.of()
                : summaries.stream()
                        .filter(s -> s != null && s.taskId() != null)
                        .toList();
        insights = insights == null
                ? List.of()
                : insights.stream()
                        .filter(i -> i != null && !i.isBlank())
                        .map(String::strip)
                        .toList();
    }

    public record Summary(Long taskId, String summary) {}

    public static final String SCHEMA = """
            {
              "type": "object",
              "properties": {
                "analysis": {"type": "string"},
                "summaries": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "properties": {
                      "taskId":  {"type": "integer"},
                      "summary": {"type": "string"}
                    },
                    "required": ["taskId", "summary"]
                  }
                },
                "nextTaskId": {"type": ["integer", "null"]},
                "why":        {"type": "string"},
                "insights":   {"type": "array", "items": {"type": "string"}}
              },
              "required": ["analysis", "summaries", "nextTaskId", "why", "insights"]
            }
            """;
}
