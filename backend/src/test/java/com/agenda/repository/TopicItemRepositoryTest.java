package com.agenda.repository;

import com.agenda.model.AdvisoryState;
import com.agenda.model.EffortEstimate;
import com.agenda.model.SignalLog;
import com.agenda.model.TopicItem;
import com.agenda.model.TopicState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class TopicItemRepositoryTest {

    @Autowired
    private TopicItemRepository topicItemRepository;

    @Autowired
    private SignalLogRepository signalLogRepository;

    @Autowired
    private AdvisoryStateRepository advisoryStateRepository;

    @Test
    void testTopicItemPersistenceAndQueries() {
        TopicItem item = TopicItem.builder()
                .title("Migration SAA")
                .currentSummary("En attente de CSI pour les tests")
                .state(TopicState.WAITING_ON_OTHER)
                .waitingOn("CSI")
                .wakeUpAt(LocalDateTime.now().plusDays(5))
                .estimatedEffort(EffortEstimate.QUICK_WIN)
                .contextData("{\"tags\":[\"api\",\"saa\"]}")
                .build();

        TopicItem saved = topicItemRepository.save(item);
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isNotNull();

        List<TopicItem> waitingItems = topicItemRepository.findByState(TopicState.WAITING_ON_OTHER);
        assertThat(waitingItems).isNotEmpty();

        Optional<TopicItem> found = topicItemRepository.findFirstByTitleIgnoreCase("migration saa");
        assertThat(found).isPresent();
        assertThat(found.get().getWaitingOn()).isEqualTo("CSI");
    }

    @Test
    void testSignalLogAndAdvisoryStatePersistence() {
        SignalLog log = SignalLog.builder()
                .rawContent("Pas de dispo cette semaine pour CSI sur BIG")
                .build();
        SignalLog savedLog = signalLogRepository.save(log);
        assertThat(savedLog.getId()).isNotNull();

        AdvisoryState advisory = AdvisoryState.builder()
                .recommendationText("Pendant que BIG attend CSI, traite CDS qui est urgent.")
                .reasoning("BIG bloqué jusqu'à lundi, CDS est le prochain livrable prioritaire.")
                .build();
        AdvisoryState savedAdvisory = advisoryStateRepository.save(advisory);
        assertThat(savedAdvisory.getId()).isNotNull();

        Optional<AdvisoryState> latest = advisoryStateRepository.findTopByOrderByComputedAtDesc();
        assertThat(latest).isPresent();
        assertThat(latest.get().getRecommendationText()).contains("BIG attend CSI");
    }
}
