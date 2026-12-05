package com.braindump.dto;

import com.braindump.model.Task;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record Dashboard(
        Next next,
        List<String> insights,
        List<Task> quickWins,
        List<Task> todo,
        List<Task> waiting,
        List<Task> done,
        List<AgendaEntry> agenda,
        List<Category> categories,
        Status status) {

    /** La tâche recommandée par la dernière réflexion (null si elle n'est plus à faire). */
    public record Next(Task task, String why, String analysis, String model, LocalDateTime at) {}

    public record AgendaEntry(LocalDate date, Kind kind, Long taskId, String title) {

        public enum Kind {
            DUE,
            WAKE_UP
        }
    }

    public record Category(String name, long open) {}

    /**
     * Tout ce que la barre d'état affiche. {@code missing} : modèles conseillés absents (à installer par {@code ollama
     * pull}). {@code reflectionAt} : réflexion planifiée (null si aucune).
     */
    public record Status(
            boolean ollama,
            String triageModel,
            String reflectionModel,
            List<String> missing,
            List<String> installed,
            long pending,
            long processing,
            boolean reflecting,
            LocalDateTime reflectionAt,
            LocalDateTime nextRetryAt,
            String lastError,
            String mode,
            LocalDateTime testCopiedAt) {

        public boolean busy() {
            return pending > 0 || processing > 0 || reflecting || reflectionAt != null;
        }
    }
}
