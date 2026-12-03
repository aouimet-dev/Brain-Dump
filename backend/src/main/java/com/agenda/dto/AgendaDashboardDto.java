package com.agenda.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgendaDashboardDto {
    private AdvisoryDto activeAdvisory;
    private List<TopicItemDto> actionableTopics;
    private List<TopicItemDto> waitingTopics;
    private List<TopicItemDto> doneTopics;
    private List<SignalLogDto> recentSignals;
}
