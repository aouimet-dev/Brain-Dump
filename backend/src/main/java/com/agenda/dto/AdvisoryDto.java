package com.agenda.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdvisoryDto {
    private Long id;
    private String recommendationText;
    private Long suggestedTopicId;
    private String suggestedTopicTitle;
    private String reasoning;
    private LocalDateTime computedAt;
}
