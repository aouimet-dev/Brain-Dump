package com.braindump.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.List;

/** Ce que l'utilisateur a écrit, tel quel. Sert à l'affichage ; le modèle ne le voit qu'une fois, au triage. */
@Entity
@Table(name = "dumps")
public class Dump {

    public enum Status {
        PENDING,
        PROCESSING,
        DONE,
        FAILED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;

    /** Changements appliqués, lisibles, un par ligne. */
    @Column(columnDefinition = "TEXT")
    private String changes;

    private int attempts;
    private String error;
    private LocalDateTime createdAt;
    private LocalDateTime processedAt;

    protected Dump() {}

    public Dump(String content, LocalDateTime now) {
        this.content = content;
        this.createdAt = now;
    }

    public void processing() {
        status = Status.PROCESSING;
    }

    public void pending() {
        status = Status.PENDING;
    }

    public void done(List<String> applied, LocalDateTime now) {
        status = Status.DONE;
        changes = applied.isEmpty() ? null : String.join("\n", applied);
        error = null;
        processedAt = now;
    }

    /** Sortie illisible du modèle : deux échecs de suite et le dump est mis de côté (bouton « Réessayer »). */
    public void invalid(String message, LocalDateTime now) {
        attempts++;
        error = message;
        if (attempts >= 2) {
            status = Status.FAILED;
            processedAt = now;
        } else {
            status = Status.PENDING;
        }
    }

    public void retry() {
        status = Status.PENDING;
        attempts = 0;
        error = null;
    }

    public Long getId() {
        return id;
    }

    public String getContent() {
        return content;
    }

    public Status getStatus() {
        return status;
    }

    public List<String> getChanges() {
        return changes == null ? List.of() : changes.lines().toList();
    }

    public String getError() {
        return error;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getProcessedAt() {
        return processedAt;
    }
}
