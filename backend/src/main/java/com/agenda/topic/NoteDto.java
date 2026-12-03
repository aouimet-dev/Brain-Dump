package com.agenda.topic;

import java.time.LocalDateTime;

public record NoteDto(Long id, Long topicId, String content, LocalDateTime createdAt) {

    public static NoteDto of(Note n) {
        return new NoteDto(n.getId(), n.getTopicId(), n.getRawContent(), n.getCreatedAt());
    }
}
