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
public class SignalLogDto {
    private Long id;
    private Long topicId;
    private String topicTitle;
    private String rawContent;
    private LocalDateTime createdAt;
}
