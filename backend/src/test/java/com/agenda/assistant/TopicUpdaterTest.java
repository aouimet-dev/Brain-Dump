package com.agenda.assistant;

import com.agenda.assistant.Interpretation.Action;
import com.agenda.assistant.Operation.Field;
import com.agenda.topic.Effort;
import com.agenda.topic.Priority;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicState;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static com.agenda.TestTopics.topic;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TopicUpdaterTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 2, 14, 0); // mercredi

    // ── Aides ─────────────────────────────────────────────────────────────────

    /** Construit une opération : tous les champs UNCHANGED sauf ceux qu'on pose. */
    private static final class Op {
        private String kind = "UPDATE";
        private String mergeTarget;
        private Field title, summary, nextStep, state, waitingOn, wake, due, priority, effort;
        private final List<String> add = new ArrayList<>();
        private final List<String> remove = new ArrayList<>();

        Op kind(String k) { kind = k; return this; }
        Op title(Field f) { title = f; return this; }
        Op summary(Field f) { summary = f; return this; }
        Op nextStep(Field f) { nextStep = f; return this; }
        Op state(Field f) { state = f; return this; }
        Op waitingOn(Field f) { waitingOn = f; return this; }
        Op wake(Field f) { wake = f; return this; }
        Op due(Field f) { due = f; return this; }
        Op priority(Field f) { priority = f; return this; }
        Op effort(Field f) { effort = f; return this; }
        Op add(String... a) { add.addAll(List.of(a)); return this; }
        Op remove(String... a) { remove.addAll(List.of(a)); return this; }

        Operation build() {
            return new Operation(kind, mergeTarget, title, summary, nextStep, state, waitingOn, wake, due, priority, effort,
                    add, remove);
        }
    }

    private static Op op() {
        return new Op();
    }

    private static Field set(String value) {
        return Field.set(value);
    }

    private static Field clear() {
        return Field.clear();
    }

    private static Change apply(Topic topic, Op op) {
        return TopicUpdater.apply(topic, op.build(), false, NOW);
    }

    /** L'ancien format d'action (mode hors-ligne / prompt principal) doit se comporter comme avant. */
    private static Action action(String kind, String state, String waitingOn, String wake, String due) {
        return new Action(kind, "BIG", 1L, "texte", state, waitingOn, wake, due, null, null, null, null);
    }

    private static Change apply(Topic topic, Action action, boolean created) {
        return TopicUpdater.apply(topic, Operation.fromAction(action), created, NOW);
    }

    // ── Comportement historique (actions converties) ──────────────────────────

    @Test
    void waitingOnSomeoneParksTheProjectUntilTheGivenDate() {
        var topic = topic(1, "BIG");
        var change = apply(topic, action("NOTE", "WAITING_ON_OTHER", "CSI", "2026-12-07", null), false);

        assertThat(topic.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(topic.getWaitingOn()).isEqualTo("CSI");
        assertThat(topic.getWakeUpAt()).isEqualTo(LocalDateTime.of(2026, 12, 7, 9, 0));
        assertThat(change.kind()).isEqualTo(Change.Kind.WAITING);
        assertThat(change.detail()).startsWith("En attente de CSI");
    }

    @Test
    void waitingWithoutDateComesBackInThreeDays() {
        var topic = topic(1, "BIG");
        apply(topic, action("NOTE", null, "Marie", null, null), false);

        assertThat(topic.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(topic.getWakeUpAt()).isEqualTo(LocalDateTime.of(2026, 12, 5, 9, 0));
    }

    @Test
    void wakeUpDateInThePastIsIgnored() {
        var topic = topic(1, "BIG");
        apply(topic, action("NOTE", "WAITING_ON_OTHER", "CSI", "2026-11-01", null), false);
        assertThat(topic.getWakeUpAt().toLocalDate()).isEqualTo(LocalDate.of(2026, 12, 5));
    }

    @Test
    void waitingOnMyselfMeansItIsMyTurn() {
        var topic = topic(1, "Desjardins");
        apply(topic, action("NOTE", "WAITING_ON_OTHER", "moi", null, null), false);
        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(topic.getWaitingOn()).isNull();
    }

    @Test
    void postponeDefaultsToTomorrowMorning() {
        var topic = topic(1, "BIG");
        var change = apply(topic, action("POSTPONE", null, null, null, null), false);

        assertThat(topic.getState()).isEqualTo(TopicState.SNOOZED);
        assertThat(topic.getWakeUpAt()).isEqualTo(LocalDateTime.of(2026, 12, 3, 9, 0));
        assertThat(change.kind()).isEqualTo(Change.Kind.POSTPONED);
    }

    @Test
    void completeMarksDone() {
        var topic = topic(1, "BIG");
        assertThat(apply(topic, action("COMPLETE", null, null, null, null), false).kind()).isEqualTo(Change.Kind.COMPLETED);
        assertThat(topic.getState()).isEqualTo(TopicState.DONE);
    }

    @Test
    void noteRecordsSummaryNextStepDuePriorityAndEffort() {
        var topic = topic(1, "BIG");
        var action = new Action("NOTE", "BIG", 1L, "x", null, null, null, "2026-12-11T00:00:00",
                "HIGH", "QUICK_WIN", "Qualifs à préparer.", "Envoyer le courriel à CSI");
        var change = apply(topic, action, false);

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
        var change = apply(topic, action, false);

        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(topic.getDueOn()).isNull();
        assertThat(topic.getPriority()).isEqualTo(Priority.NORMAL);
        assertThat(change.kind()).isEqualTo(Change.Kind.UPDATED);
    }

    @Test
    void newInformationOnADoneProjectReopensIt() {
        var topic = topic(1, "BIG", TopicState.DONE);
        var change = apply(topic, action("NOTE", null, null, null, null), false);
        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(change.kind()).isEqualTo(Change.Kind.REOPENED);
    }

    @Test
    void activatingClearsTheWaitingPerson() {
        var topic = topic(1, "BIG");
        topic.park(TopicState.WAITING_ON_OTHER, "CSI", NOW.plusDays(2));
        apply(topic, action("NOTE", "ACTIONABLE", null, null, null), false);
        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(topic.getWaitingOn()).isNull();
    }

    @Test
    void createdProjectIsReportedAsCreated() {
        assertThat(apply(topic(1, "Zeta"), action("NOTE", null, null, null, null), true).kind())
                .isEqualTo(Change.Kind.CREATED);
    }

    // ── Tri-état : UNCHANGED / SET / CLEAR ────────────────────────────────────

    private static Topic fullTopic() {
        var topic = topic(1, "BIG");
        topic.setCurrentSummary("Résumé");
        topic.setNextStep("Étape");
        topic.setDueOn(LocalDate.of(2026, 12, 20));
        topic.setPriority(Priority.HIGH);
        topic.setEffort(Effort.DEEP_WORK);
        topic.park(TopicState.WAITING_ON_OTHER, "Paul", LocalDateTime.of(2026, 12, 9, 9, 0));
        return topic;
    }

    @Test
    void unchangedFieldsLeaveTheProjectUntouched() {
        var topic = fullTopic();
        var change = apply(topic, op());

        assertThat(topic.getCurrentSummary()).isEqualTo("Résumé");
        assertThat(topic.getNextStep()).isEqualTo("Étape");
        assertThat(topic.getDueOn()).isEqualTo(LocalDate.of(2026, 12, 20));
        assertThat(topic.getPriority()).isEqualTo(Priority.HIGH);
        assertThat(topic.getEffort()).isEqualTo(Effort.DEEP_WORK);
        assertThat(topic.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(topic.getWaitingOn()).isEqualTo("Paul");
        assertThat(topic.getWakeUpAt()).isEqualTo(LocalDateTime.of(2026, 12, 9, 9, 0));
        assertThat(change.kind()).isEqualTo(Change.Kind.UPDATED);
    }

    @Test
    void missingOrUnknownModesCountAsUnchanged() {
        var topic = fullTopic();
        apply(topic, op().due(new Field("PEUT-ÊTRE", "2026-12-25")).priority(new Field(null, "LOW")));

        assertThat(topic.getDueOn()).isEqualTo(LocalDate.of(2026, 12, 20));
        assertThat(topic.getPriority()).isEqualTo(Priority.HIGH);
    }

    @Test
    void clearDueDateRemovesIt() {
        var topic = fullTopic();
        var change = apply(topic, op().due(clear()));

        assertThat(topic.getDueOn()).isNull();
        assertThat(change.kind()).isEqualTo(Change.Kind.CLEARED);
        assertThat(change.detail()).isEqualTo("Échéance retirée");
    }

    @Test
    void clearSummaryNextStepPriorityAndEffort() {
        var topic = fullTopic();
        apply(topic, op().summary(clear()).nextStep(clear()).priority(clear()).effort(clear()));

        assertThat(topic.getCurrentSummary()).isNull();
        assertThat(topic.getNextStep()).isNull();
        assertThat(topic.getPriority()).isEqualTo(Priority.NORMAL);
        assertThat(topic.getEffort()).isEqualTo(Effort.UNKNOWN);
    }

    @Test
    void noLongerWaitingForPaulMakesTheProjectActionable() {
        var topic = fullTopic();
        var change = apply(topic, op().waitingOn(clear()));

        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(topic.getWaitingOn()).isNull();
        assertThat(change.kind()).isEqualTo(Change.Kind.CLEARED);
        assertThat(change.detail()).contains("Plus en attente");
    }

    @Test
    void notUrgentAnymoreSetsNormalPriority() {
        var topic = fullTopic();
        var change = apply(topic, op().priority(set("NORMAL")));
        assertThat(topic.getPriority()).isEqualTo(Priority.NORMAL);
        assertThat(change.kind()).isEqualTo(Change.Kind.UPDATED);
    }

    @Test
    void setReplacesSummaryNextStepAndDueDate() {
        var topic = fullTopic();
        var change = apply(topic, op().summary(set("Périmètre réduit à l'API."))
                .nextStep(set("Définir les endpoints")).due(set("2026-12-31")));

        assertThat(topic.getCurrentSummary()).isEqualTo("Périmètre réduit à l'API.");
        assertThat(topic.getNextStep()).isEqualTo("Définir les endpoints");
        assertThat(topic.getDueOn()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(change.detail()).contains("Prochaine étape : Définir les endpoints", "Échéance");
    }

    @Test
    void setWithBlankNullTextOrUnreadableValueIsIgnored() {
        var topic = fullTopic();
        apply(topic, op().summary(set("  ")).nextStep(set("null")).due(set("jamais"))
                .priority(set("TRÈS")).effort(set("?")).state(set("PEUT-ÊTRE")));

        assertThat(topic.getCurrentSummary()).isEqualTo("Résumé");
        assertThat(topic.getNextStep()).isEqualTo("Étape");
        assertThat(topic.getDueOn()).isEqualTo(LocalDate.of(2026, 12, 20));
        assertThat(topic.getPriority()).isEqualTo(Priority.HIGH);
        assertThat(topic.getEffort()).isEqualTo(Effort.DEEP_WORK);
        assertThat(topic.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
    }

    @Test
    void clearingTheStateIsMeaninglessAndIgnored() {
        var topic = fullTopic();
        apply(topic, op().state(clear()));
        assertThat(topic.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
    }

    @Test
    void settingANewWakeUpDateOnAParkedProjectKeepsItParked() {
        var topic = fullTopic();
        apply(topic, op().wake(set("2026-12-14")));

        assertThat(topic.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(topic.getWakeUpAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 9, 0));
    }

    @Test
    void clearingTheWakeUpDateKeepsTheProjectParkedWithoutDate() {
        var topic = fullTopic();
        var change = apply(topic, op().wake(clear()));

        assertThat(topic.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(topic.getWakeUpAt()).isNull();
        assertThat(change.kind()).isEqualTo(Change.Kind.CLEARED);
    }

    @Test
    void changingWhoWeWaitForKeepsTheExistingReturnDate() {
        var topic = fullTopic();
        var change = apply(topic, op().waitingOn(set("Marie")));

        assertThat(topic.getWaitingOn()).isEqualTo("Marie");
        assertThat(topic.getWakeUpAt()).isEqualTo(LocalDateTime.of(2026, 12, 9, 9, 0));
        assertThat(change.kind()).isEqualTo(Change.Kind.WAITING);
    }

    @Test
    void explicitStatesAreApplied() {
        var snoozed = topic(1, "A");
        assertThat(apply(snoozed, op().state(set("SNOOZED")).wake(set("2026-12-10"))).kind()).isEqualTo(Change.Kind.POSTPONED);
        assertThat(snoozed.getState()).isEqualTo(TopicState.SNOOZED);
        assertThat(snoozed.getWakeUpAt()).isEqualTo(LocalDateTime.of(2026, 12, 10, 9, 0));

        var done = topic(2, "B");
        assertThat(apply(done, op().state(set("DONE"))).kind()).isEqualTo(Change.Kind.COMPLETED);
        assertThat(done.getState()).isEqualTo(TopicState.DONE);
    }

    // ── REOPEN / réouverture automatique ──────────────────────────────────────

    @Test
    void reopenActivatesADoneProject() {
        var topic = topic(1, "BIG", TopicState.DONE);
        var change = apply(topic, op().kind("REOPEN").nextStep(set("Reprendre les tests")));

        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(topic.getNextStep()).isEqualTo("Reprendre les tests");
        assertThat(change.kind()).isEqualTo(Change.Kind.REOPENED);
    }

    @Test
    void metadataOnlyChangeOnADoneProjectDoesNotReopenIt() {
        var topic = topic(1, "BIG", TopicState.DONE);
        var change = apply(topic, op().priority(set("LOW")));

        assertThat(topic.getState()).isEqualTo(TopicState.DONE);
        assertThat(change.kind()).isEqualTo(Change.Kind.UPDATED);
    }

    @Test
    void newWorkContentOnADoneProjectReopensIt() {
        var topic = topic(1, "BIG", TopicState.DONE);
        var change = apply(topic, op().summary(set("Ça reprend.")));

        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(change.kind()).isEqualTo(Change.Kind.REOPENED);
    }

    // ── RENAME et alias ───────────────────────────────────────────────────────

    @Test
    void renameKeepsTheOldNameAsAnAlias() {
        var topic = topic(1, "ABR");
        var change = apply(topic, op().kind("RENAME").title(set("ABR-v2")));

        assertThat(topic.getTitle()).isEqualTo("ABR-v2");
        assertThat(topic.aliases()).containsExactly("ABR");
        assertThat(change.kind()).isEqualTo(Change.Kind.RENAMED);
        assertThat(change.title()).isEqualTo("ABR-v2");
        assertThat(change.detail()).isEqualTo("Renommé : ABR → ABR-v2");
    }

    @Test
    void renamingToAnExistingAliasDoesNotDuplicateIt() {
        var topic = topic(1, "ats-client", "ATS");
        apply(topic, op().kind("RENAME").title(set("ATS")));

        assertThat(topic.getTitle()).isEqualTo("ATS");
        assertThat(topic.aliases()).containsExactly("ats-client");
    }

    @Test
    void renamingOnlyTheCaseAddsNoAlias() {
        var topic = topic(1, "abr");
        apply(topic, op().kind("RENAME").title(set("ABR")));

        assertThat(topic.getTitle()).isEqualTo("ABR");
        assertThat(topic.aliases()).isEmpty();
    }

    @Test
    void renameToTheSameTitleOrWithClearIsIgnored() {
        var topic = topic(1, "ABR");
        var same = apply(topic, op().kind("RENAME").title(set("ABR")));
        apply(topic, op().kind("RENAME").title(clear()));

        assertThat(topic.getTitle()).isEqualTo("ABR");
        assertThat(topic.aliases()).isEmpty();
        assertThat(same.kind()).isEqualTo(Change.Kind.UPDATED);
    }

    @Test
    void renameOnADoneProjectDoesNotReopenIt() {
        var topic = topic(1, "ABR", TopicState.DONE);
        apply(topic, op().kind("RENAME").title(set("ABR-v2")));
        assertThat(topic.getState()).isEqualTo(TopicState.DONE);
    }

    @Test
    void addAliasIsRememberedAndDuplicatesAreIgnored() {
        var topic = topic(1, "ats-client");
        var change = apply(topic, op().add("ATS", "ats client", "ats-client", "  "));

        assertThat(topic.aliases()).containsExactly("ATS");
        assertThat(change.kind()).isEqualTo(Change.Kind.ALIASED);
        assertThat(change.detail()).isEqualTo("Alias : ATS");
    }

    @Test
    void overlongAliasIsIgnored() {
        var topic = topic(1, "ats-client");
        apply(topic, op().add("le projet de migration complet du client ATS"));
        assertThat(topic.aliases()).isEmpty();
    }

    @Test
    void removeAliasDropsItButNeverTheTitle() {
        var topic = topic(1, "ats-client", "ATS", "client");
        var change = apply(topic, op().remove("ats", "ats-client"));

        assertThat(topic.aliases()).containsExactly("client");
        assertThat(topic.getTitle()).isEqualTo("ats-client");
        assertThat(change.kind()).isEqualTo(Change.Kind.ALIASED);
    }

    // ── DELETE / MERGE_INTO ne s'appliquent jamais ────────────────────────────

    @Test
    void deleteAndMergeAreNeverApplied() {
        var topic = topic(1, "ABR");
        assertThatThrownBy(() -> apply(topic, op().kind("DELETE"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> apply(topic, op().kind("MERGE_INTO"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(topic.getTitle()).isEqualTo("ABR");
        assertThat(topic.getState()).isEqualTo(TopicState.ACTIONABLE);
    }

    @Test
    void unknownKindIsAPlainUpdate() {
        var topic = fullTopic();
        var change = apply(topic, op().kind("N'IMPORTE QUOI"));
        assertThat(change.kind()).isEqualTo(Change.Kind.UPDATED);
    }

    @Test
    void completeAndPostponeStillWorkFromOperations() {
        var a = topic(1, "A");
        assertThat(apply(a, op().kind("COMPLETE")).kind()).isEqualTo(Change.Kind.COMPLETED);
        assertThat(a.getState()).isEqualTo(TopicState.DONE);

        var b = topic(2, "B");
        var change = apply(b, op().kind("POSTPONE").wake(set("2026-12-08")));
        assertThat(change.kind()).isEqualTo(Change.Kind.POSTPONED);
        assertThat(b.getWakeUpAt()).isEqualTo(LocalDateTime.of(2026, 12, 8, 9, 0));
    }
}
