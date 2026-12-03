package com.agenda.topic;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record TopicDto(
        Long id,
        String title,
        List<String> aliases,
        String summary,
        String nextStep,
        TopicState state,
        String waitingOn,
        LocalDateTime wakeUpAt,
        LocalDate dueOn,
        Priority priority,
        Effort effort,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static TopicDto of(Topic t) {
        return new TopicDto(t.getId(), t.getTitle(), List.copyOf(t.aliases()), t.getCurrentSummary(), t.getNextStep(),
                t.getState(), t.getWaitingOn(), t.getWakeUpAt(), t.getDueOn(), t.getPriority(), t.getEffort(),
                t.getCreatedAt(), t.getUpdatedAt());
    }
}
