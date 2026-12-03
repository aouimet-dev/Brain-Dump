package com.agenda.dto;

import com.agenda.model.EffortEstimate;
import com.agenda.model.TopicState;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TopicItemDto {
    private Long id;
    private String title;
    private String currentSummary;
    private TopicState state;
    private String waitingOn;
    private LocalDateTime wakeUpAt;
    private EffortEstimate estimatedEffort;
    private String contextData;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
