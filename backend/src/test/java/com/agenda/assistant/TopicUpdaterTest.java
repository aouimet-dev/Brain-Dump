package com.agenda.assistant;

import com.agenda.assistant.Interpretation.Action;
import com.agenda.topic.Effort;
import com.agenda.topic.Priority;
import com.agenda.topic.TopicState;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static com.agenda.TestTopics.topic;
import static org.assertj.core.api.Assertions.assertThat;

class TopicUpdaterTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 2, 14, 0); // mercredi

    private static Action action(String kind, String state, String waitingOn, String wake, String due) {
        return new Action(kind, "BIG", 1L, "texte", state, waitingOn, wake, due, null, null, null, null);
    }

    @Test
    void waitingOnSomeoneParksTheProjectUntilTheGivenDate() {
        var topic = topic(1, "BIG");
        var change = TopicUpdater.apply(topic, action("NOTE", "WAITING_ON_OTHER", "CSI", "2026-12-07", null), false, NOW);

        assertThat(topic.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(topic.getWaitingOn()).isEqualTo("CSI");
        assertThat(topic.getWakeUpAt()).isEqualTo(LocalDateTime.of(2026, 12, 7, 9, 0));
        assertThat(change.kind()).isEqualTo(Change.Kind.WAITING);
        assertThat(change.detail()).startsWith("En attente de CSI");
    }

    @Test
    void waitingWithoutDateComesBackInThreeDays() {
        var topic = topic(1, "BIG");
        TopicUpdater.apply(topic, action("NOTE", null, "Marie", null, null), false, NOW);

        assertThat(topic.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(topic.getWakeUpAt()).isEqualTo(LocalDateTime.of(2026, 12, 5, 9, 0));
    }

    @Test
    void wakeUpDateInThePastIsIgnored() {
        var topic = topic(1, "BIG");
        TopicUpdater.apply(topic, action("NOTE", "WAITING_ON_OTHER", "CSI", "2026-11-01", null), false, NOW);
        assertThat(topic.getWakeUpAt().toLocalDate()).isEqualTo(LocalDate.of(2026, 12, 5));
    }

    @Test
    void waitingOnMyselfMeansItIsMyTurn() {
        var topic = topic(1, "Desjardins");
        TopicUpdater.apply(topic, action("NOTE", "WAITING_ON_OTHER", "moi", null, null), false, NOW);
        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(topic.getWaitingOn()).isNull();
    }

    @Test
    void postponeDefaultsToTomorrowMorning() {
        var topic = topic(1, "BIG");
        var change = TopicUpdater.apply(topic, action("POSTPONE", null, null, null, null), false, NOW);

        assertThat(topic.getState()).isEqualTo(TopicState.SNOOZED);
        assertThat(topic.getWakeUpAt()).isEqualTo(LocalDateTime.of(2026, 12, 3, 9, 0));
        assertThat(change.kind()).isEqualTo(Change.Kind.POSTPONED);
    }

    @Test
    void completeMarksDone() {
        var topic = topic(1, "BIG");
        assertThat(TopicUpdater.apply(topic, action("COMPLETE", null, null, null, null), false, NOW).kind())
                .isEqualTo(Change.Kind.COMPLETED);
        assertThat(topic.getState()).isEqualTo(TopicState.DONE);
    }

    @Test
    void noteRecordsSummaryNextStepDuePriorityAndEffort() {
        var topic = topic(1, "BIG");
        var action = new Action("NOTE", "BIG", 1L, "x", null, null, null, "2026-12-11T00:00:00",
                "HIGH", "QUICK_WIN", "Qualifs à préparer.", "Envoyer le courriel à CSI");
        var change = TopicUpdater.apply(topic, action, false, NOW);

        assertThat(topic.getCurrentSummary()).isEqualTo("Qualifs à préparer.");
        assertThat(topic.getNextStep()).isEqualTo("Envoyer le courriel à CSI");
        assertThat(topic.getDueOn()).isEqualTo(LocalDate.of(2026, 12, 11));
        assertThat(topic.getPriority()).isEqualTo(Priority.HIGH);
        assertThat(topic.getEffort()).isEqualTo(Effort.QUICK_WIN);
        assertThat(change.detail()).contains("Prochaine étape", "Priorité haute", "Échéance");
    }

    @Test
    void unreadableValuesFromTheModelAreIgnored() {
        var topic = topic(1, "BIG");
        var action = new Action("bof", "BIG", 1L, "x", "PEUT-ÊTRE", "null", "demain", "jamais", "TRÈS", "?", null, " ");
        var change = TopicUpdater.apply(topic, action, false, NOW);

        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(topic.getDueOn()).isNull();
        assertThat(topic.getPriority()).isEqualTo(Priority.NORMAL);
        assertThat(change.kind()).isEqualTo(Change.Kind.UPDATED);
    }

    @Test
    void newInformationOnADoneProjectReopensIt() {
        var topic = topic(1, "BIG", TopicState.DONE);
        var change = TopicUpdater.apply(topic, action("NOTE", null, null, null, null), false, NOW);
        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(change.kind()).isEqualTo(Change.Kind.REOPENED);
    }

    @Test
    void activatingClearsTheWaitingPerson() {
        var topic = topic(1, "BIG");
        topic.park(TopicState.WAITING_ON_OTHER, "CSI", NOW.plusDays(2));
        TopicUpdater.apply(topic, action("NOTE", "ACTIONABLE", null, null, null), false, NOW);
        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(topic.getWaitingOn()).isNull();
    }

    @Test
    void createdProjectIsReportedAsCreated() {
        assertThat(TopicUpdater.apply(topic(1, "Zeta"), action("NOTE", null, null, null, null), true, NOW).kind())
                .isEqualTo(Change.Kind.CREATED);
    }
}
