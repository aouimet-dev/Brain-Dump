package com.agenda.planning;

import com.agenda.topic.Effort;
import com.agenda.topic.Priority;
import com.agenda.topic.TopicState;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static com.agenda.TestTopics.topic;
import static org.assertj.core.api.Assertions.assertThat;

class PriorityEngineTest {

    private static final LocalDateTime AFTERNOON = LocalDateTime.of(2026, 12, 2, 14, 0);
    private static final LocalDateTime MORNING = LocalDateTime.of(2026, 12, 2, 9, 0);

    @Test
    void onlyActionableProjectsAreRanked() {
        var ranked = PriorityEngine.rank(List.of(
                topic(1, "A"), topic(2, "B", TopicState.DONE), topic(3, "C", TopicState.WAITING_ON_OTHER)), AFTERNOON);
        assertThat(ranked).extracting(r -> r.topic().getTitle()).containsExactly("A");
    }

    @Test
    void overdueBeatsHighPriority() {
        var important = topic(1, "Important");
        important.setPriority(Priority.HIGH);
        var late = topic(2, "En retard");
        late.setDueOn(AFTERNOON.toLocalDate().minusDays(1));

        var ranked = PriorityEngine.rank(List.of(important, late), AFTERNOON);
        assertThat(ranked.getFirst().topic()).isSameAs(late);
        assertThat(ranked.getFirst().reasons()).contains("En retard de 1 j");
    }

    @Test
    void quickWinGoesBeforeAnEquivalentProject() {
        var quick = topic(1, "Rapide");
        quick.setEffort(Effort.QUICK_WIN);
        var ranked = PriorityEngine.rank(List.of(topic(2, "Normal"), quick), AFTERNOON);
        assertThat(ranked.getFirst().topic()).isSameAs(quick);
    }

    @Test
    void deepWorkIsFavouredInTheMorning() {
        var deep = topic(1, "Fond");
        deep.setEffort(Effort.DEEP_WORK);
        assertThat(PriorityEngine.score(deep, MORNING).score())
                .isGreaterThan(PriorityEngine.score(deep, AFTERNOON).score());
    }

    @Test
    void projectBackFromWaitingAndForgottenProjectsRiseUp() {
        var back = topic(1, "Revenu");
        back.setWakeUpAt(AFTERNOON.minusHours(3));
        var forgotten = topic(2, "Oublié");
        forgotten.setUpdatedAt(AFTERNOON.minusDays(5));

        assertThat(PriorityEngine.score(back, AFTERNOON).reasons()).contains("De retour d'attente");
        assertThat(PriorityEngine.score(forgotten, AFTERNOON).reasons()).contains("Pas touché depuis 5 j");
        assertThat(PriorityEngine.score(topic(3, "Neutre"), AFTERNOON).score()).isEqualTo(15);
    }

    @Test
    void lowPriorityWithoutPressureComesLast() {
        var low = topic(1, "Bas");
        low.setPriority(Priority.LOW);
        var ranked = PriorityEngine.rank(List.of(low, topic(2, "Normal")), AFTERNOON);
        assertThat(ranked.getLast().topic()).isSameAs(low);
    }
}
