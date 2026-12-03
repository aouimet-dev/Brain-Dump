package com.agenda.topic;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Un projet / sujet suivi par l'agent. Les colonnes historiques (topic_items) sont conservées. */
@Entity
@Table(name = "topic_items")
public class Topic {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    /** Autres noms sous lesquels l'utilisateur désigne ce projet (appris au fil des conversations). */
    @Convert(converter = AliasesConverter.class)
    @Column(columnDefinition = "TEXT")
    private List<String> aliases = new ArrayList<>();

    @Column(columnDefinition = "TEXT")
    private String currentSummary;

    /** La prochaine action concrète : ce que l'utilisateur n'a plus à réfléchir. */
    @Column(columnDefinition = "TEXT")
    private String nextStep;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TopicState state = TopicState.ACTIONABLE;

    private String waitingOn;

    private LocalDateTime wakeUpAt;

    private LocalDate dueOn;

    @Enumerated(EnumType.STRING)
    private Priority priority = Priority.NORMAL;

    @Enumerated(EnumType.STRING)
    private Effort estimatedEffort = Effort.UNKNOWN;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    protected Topic() {
    }

    public Topic(String title) {
        this.title = title;
    }

    @PrePersist
    void onCreate() {
        createdAt = updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    /** Le titre puis les alias : tous les noms sous lesquels ce projet peut être reconnu. */
    public Stream<String> names() {
        return Stream.concat(Stream.of(title), aliases().stream());
    }

    public void addAlias(String alias) {
        if (aliases == null) {
            aliases = new ArrayList<>();
        } else if (!(aliases instanceof ArrayList)) {
            aliases = new ArrayList<>(aliases);
        }
        aliases.add(alias);
    }

    public void removeAliasIf(Predicate<String> predicate) {
        aliases = aliases().stream().filter(predicate.negate()).collect(Collectors.toCollection(ArrayList::new));
    }

    public void park(TopicState parkedState, String waitingOn, LocalDateTime wakeUpAt) {
        this.state = parkedState;
        this.waitingOn = waitingOn;
        this.wakeUpAt = wakeUpAt;
    }

    public void activate() {
        this.state = TopicState.ACTIONABLE;
        this.waitingOn = null;
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public List<String> aliases() { return aliases == null ? List.of() : aliases; }
    public String getCurrentSummary() { return currentSummary; }
    public void setCurrentSummary(String currentSummary) { this.currentSummary = currentSummary; }
    public String getNextStep() { return nextStep; }
    public void setNextStep(String nextStep) { this.nextStep = nextStep; }
    public TopicState getState() { return state; }
    public void setState(TopicState state) { this.state = state; }
    public String getWaitingOn() { return waitingOn; }
    public void setWaitingOn(String waitingOn) { this.waitingOn = waitingOn; }
    public LocalDateTime getWakeUpAt() { return wakeUpAt; }
    public void setWakeUpAt(LocalDateTime wakeUpAt) { this.wakeUpAt = wakeUpAt; }
    public LocalDate getDueOn() { return dueOn; }
    public void setDueOn(LocalDate dueOn) { this.dueOn = dueOn; }
    public Priority getPriority() { return priority == null ? Priority.NORMAL : priority; }
    public void setPriority(Priority priority) { this.priority = priority; }
    public Effort getEffort() { return estimatedEffort == null ? Effort.UNKNOWN : estimatedEffort; }
    public void setEffort(Effort effort) { this.estimatedEffort = effort; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }

    /** Pour les tests et les données de démo. */
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
