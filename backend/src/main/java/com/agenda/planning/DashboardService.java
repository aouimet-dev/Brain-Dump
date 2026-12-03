package com.agenda.planning;

import com.agenda.planning.DashboardDto.AgendaEntry;
import com.agenda.planning.DashboardDto.RankedTopic;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicDto;
import com.agenda.topic.TopicRepository;
import com.agenda.topic.TopicService;
import com.agenda.topic.TopicState;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

@Service
public class DashboardService {

    static final int AGENDA_DAYS = 14;

    private final TopicRepository topics;
    private final TopicService topicService;
    private final Clock clock;

    DashboardService(TopicRepository topics, TopicService topicService, Clock clock) {
        this.topics = topics;
        this.topicService = topicService;
        this.clock = clock;
    }

    @Transactional
    public DashboardDto dashboard() {
        topicService.wakeDue();
        var now = LocalDateTime.now(clock);
        var all = topics.findAll();

        var ranked = PriorityEngine.rank(all, now).stream()
                .map(r -> new RankedTopic(TopicDto.of(r.topic()), r.score(), r.reasons()))
                .toList();

        var waiting = all.stream()
                .filter(t -> t.getState().isParked())
                .sorted(Comparator.comparing(Topic::getWakeUpAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(TopicDto::of)
                .toList();

        var done = all.stream()
                .filter(t -> t.getState() == TopicState.DONE)
                .sorted(Comparator.comparing(Topic::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(30)
                .map(TopicDto::of)
                .toList();

        return new DashboardDto(
                ranked.isEmpty() ? null : ranked.getFirst(),
                ranked.isEmpty() ? List.of() : ranked.subList(1, ranked.size()),
                waiting, done, agenda(all, now));
    }

    /** L'horaire : échéances (y compris en retard) et retours d'attente des {@value #AGENDA_DAYS} prochains jours. */
    static List<AgendaEntry> agenda(List<Topic> all, LocalDateTime now) {
        var today = now.toLocalDate();
        var horizon = today.plusDays(AGENDA_DAYS);
        return all.stream()
                .filter(t -> t.getState().isOpen())
                .<AgendaEntry>mapMulti((t, out) -> {
                    if (t.getDueOn() != null && t.getDueOn().isBefore(horizon)) {
                        out.accept(new AgendaEntry(t.getDueOn(), AgendaEntry.Kind.DUE, t.getId(), t.getTitle()));
                    }
                    if (t.getState().isParked() && t.getWakeUpAt() != null && t.getWakeUpAt().toLocalDate().isBefore(horizon)) {
                        out.accept(new AgendaEntry(t.getWakeUpAt().toLocalDate(), AgendaEntry.Kind.WAKE_UP, t.getId(), t.getTitle()));
                    }
                })
                .sorted(Comparator.comparing(AgendaEntry::date).thenComparing(AgendaEntry::kind))
                .toList();
    }

    /** Le top des projets à faire, pour donner du contexte à l'agent. */
    @Transactional(readOnly = true)
    public List<PriorityEngine.Ranked> ranked() {
        return PriorityEngine.rank(topics.findAll(), LocalDateTime.now(clock));
    }
}
