package com.agenda.planning;

import com.agenda.topic.TopicDto;

import java.time.LocalDate;
import java.util.List;

public record DashboardDto(
        RankedTopic next,
        List<RankedTopic> queue,
        List<TopicDto> waiting,
        List<TopicDto> done,
        List<AgendaEntry> agenda) {

    public record RankedTopic(TopicDto topic, int score, List<String> reasons) {
    }

    /** Une entrée de l'horaire des prochains jours. */
    public record AgendaEntry(LocalDate date, Kind kind, Long topicId, String title) {
        public enum Kind { DUE, WAKE_UP }
    }
}
