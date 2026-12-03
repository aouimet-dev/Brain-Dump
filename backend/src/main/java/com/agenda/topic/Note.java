package com.agenda.topic;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** Journal immuable : ce que l'utilisateur a dit à propos d'un projet. */
@Entity
@Table(name = "signal_logs")
public class Note {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long topicId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String rawContent;

    private LocalDateTime createdAt;

    protected Note() {
    }

    public Note(Long topicId, String rawContent) {
        this.topicId = topicId;
        this.rawContent = rawContent;
    }

    @PrePersist
    void onCreate() {
        createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public Long getTopicId() { return topicId; }
    public String getRawContent() { return rawContent; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
