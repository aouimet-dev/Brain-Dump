package com.braindump.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Une action concrète. {@code notes} reçoit le brut de ce que l'utilisateur en a dit (triage) ; la réflexion le
 * condense dans {@code summary} puis vide {@code notes} : la mémoire reste courte quel que soit le nombre de dumps.
 */
@Entity
@Table(name = "tasks")
public class Task {

    public enum Status {
        TODO,
        WAITING,
        DONE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    private String category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.TODO;

    private boolean quick;

    @Column(columnDefinition = "TEXT")
    private String summary;

    @Column(columnDefinition = "TEXT")
    private String notes;

    private LocalDate dueOn;
    private String waitingOn;
    private LocalDateTime wakeUpAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime completedAt;

    protected Task() {}

    public Task(String title, String category, LocalDateTime now) {
        this.title = title;
        this.category = category;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void todo(LocalDateTime now) {
        status = Status.TODO;
        waitingOn = null;
        wakeUpAt = null;
        updatedAt = now;
    }

    /** En attente de quelqu'un (ou reportée si {@code who} est null) jusqu'à {@code until}. */
    public void waitFor(String who, LocalDateTime until, LocalDateTime now) {
        status = Status.WAITING;
        if (who != null) {
            waitingOn = who;
        }

        wakeUpAt = until;
        updatedAt = now;
    }

    public void complete(LocalDateTime now) {
        status = Status.DONE;
        completedAt = now;
        updatedAt = now;
    }

    public void addNote(String note, LocalDateTime now) {
        var line = "[" + now.toLocalDate() + "] " + note.strip();
        notes = notes == null || notes.isBlank() ? line : notes + "\n" + line;
        updatedAt = now;
    }

    /** Résultat de la réflexion : n'est pas une activité de l'utilisateur, {@code updatedAt} ne bouge pas. */
    public void condense(String newSummary) {
        summary = newSummary.strip();
        notes = null;
    }

    public void touch(LocalDateTime now) {
        updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public Status getStatus() {
        return status;
    }

    public boolean isQuick() {
        return quick;
    }

    public void setQuick(boolean quick) {
        this.quick = quick;
    }

    public String getSummary() {
        return summary;
    }

    public String getNotes() {
        return notes;
    }

    public LocalDate getDueOn() {
        return dueOn;
    }

    public void setDueOn(LocalDate dueOn) {
        this.dueOn = dueOn;
    }

    public String getWaitingOn() {
        return waitingOn;
    }

    public LocalDateTime getWakeUpAt() {
        return wakeUpAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public boolean isOpen() {
        return status != Status.DONE;
    }
}
