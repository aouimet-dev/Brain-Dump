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
public class SnoozeRequestDto {
    private Integer days;
    private Integer hours;
    private LocalDateTime wakeUpAt;
}
