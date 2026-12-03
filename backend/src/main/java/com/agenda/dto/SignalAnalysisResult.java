package com.agenda.dto;

import com.agenda.model.EffortEstimate;
import com.agenda.model.TopicState;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SignalAnalysisResult {
    /** Une entrée par sujet/projet distinct mentionné dans le signal (isolation stricte). */
    private List<TopicUpdateResult> topicUpdates;

    /** Titre(s) des sujets mis à jour (séparés par des virgules s'il y en a plusieurs). */
    private String targetTopicTitle;

    // Champs hérités du format mono-sujet, acceptés en entrée pour compatibilité.
    private TopicState topicState;
    private String waitingOn;
    private String wakeUpDate;
    private EffortEstimate estimatedEffort;
    private String updatedSummary;
    private List<String> contextTags;

    private String recommendationText;
    private String suggestedTopicTitle;
    private String reasoning;
}
