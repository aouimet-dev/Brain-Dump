package com.agenda.topic;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Modification manuelle d'un projet : seuls les champs non nuls sont appliqués. */
public record TopicPatch(
        String title,
        String summary,
        String nextStep,
        TopicState state,
        String waitingOn,
        LocalDateTime wakeUpAt,
        LocalDate dueOn,
        Priority priority,
        Effort effort) {
}
