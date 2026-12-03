package com.agenda.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "advisory_states")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdvisoryState {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String recommendationText;

    private Long suggestedTopicId;

    @Column(columnDefinition = "TEXT")
    private String reasoning;

    private LocalDateTime computedAt;

    @PrePersist
    public void onPrePersist() {
        if (this.computedAt == null) {
            this.computedAt = LocalDateTime.now();
        }
    }
}
