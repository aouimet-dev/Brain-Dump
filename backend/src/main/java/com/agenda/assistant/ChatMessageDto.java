package com.agenda.assistant;

import java.time.LocalDateTime;
import java.util.List;

public record ChatMessageDto(
        Long id,
        ChatMessage.Role role,
        String content,
        List<Change> changes,
        List<Clarification.Option> options,
        LocalDateTime createdAt) {
}
