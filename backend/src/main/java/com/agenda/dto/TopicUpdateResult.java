package com.agenda.dto;

import com.agenda.model.EffortEstimate;
import com.agenda.model.TopicState;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Mise à jour indépendante d'un seul sujet/projet. Chaque instance ne doit contenir
 * que des informations propres à son sujet (isolation stricte des projets).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TopicUpdateResult {
    /** Id du sujet existant reconnu par le modèle, ou null si c'est un nouveau sujet. */
    private Long existingTopicId;
    private String topicTitle;
    private TopicState topicState;
    private String waitingOn;
    private String wakeUpDate;
    private EffortEstimate estimatedEffort;
    private String updatedSummary;
    private List<String> contextTags;
}
