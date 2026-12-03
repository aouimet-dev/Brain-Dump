package com.agenda.assistant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** Un message de la conversation avec l'agent. Changements et clarification en attente sont stockés en JSON. */
@Entity
@Table(name = "chat_messages")
class ChatMessage {

    enum Role { USER, ASSISTANT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(columnDefinition = "TEXT")
    private String changes;

    /** Clarification en attente de réponse (null une fois tranchée). */
    @Column(columnDefinition = "TEXT")
    private String pending;

    private LocalDateTime createdAt;

    protected ChatMessage() {
    }

    ChatMessage(Role role, String content, String changes, String pending) {
        this.role = role;
        this.content = content;
        this.changes = changes;
        this.pending = pending;
    }

    @PrePersist
    void onCreate() {
        createdAt = LocalDateTime.now();
    }

    Long getId() { return id; }
    Role getRole() { return role; }
    String getContent() { return content; }
    String getChanges() { return changes; }
    String getPending() { return pending; }
    void clearPending() { pending = null; }
    LocalDateTime getCreatedAt() { return createdAt; }
}
