package com.braindump.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.List;

/** Le résultat d'une réflexion : la prochaine tâche, pourquoi, et ce que le modèle a remarqué. */
@Entity
@Table(name = "recommendations")
public class Recommendation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long taskId;

    @Column(columnDefinition = "TEXT")
    private String why;

    @Column(columnDefinition = "TEXT")
    private String analysis;

    /** Une observation par ligne. */
    @Column(columnDefinition = "TEXT")
    private String insights;

    private String model;
    private LocalDateTime createdAt;

    protected Recommendation() {}

    public Recommendation(
            Long taskId, String why, String analysis, List<String> insights, String model, LocalDateTime now) {
        this.taskId = taskId;
        this.why = why;
        this.analysis = analysis;
        this.insights = insights.isEmpty() ? null : String.join("\n", insights);
        this.model = model;
        this.createdAt = now;
    }

    public Long getTaskId() {
        return taskId;
    }

    public String getWhy() {
        return why;
    }

    public String getAnalysis() {
        return analysis;
    }

    public List<String> getInsights() {
        return insights == null ? List.of() : insights.lines().toList();
    }

    public String getModel() {
        return model;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
