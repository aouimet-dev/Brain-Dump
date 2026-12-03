package com.agenda.assistant;

import com.agenda.assistant.TopicResolver.Resolution;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.agenda.TestTopics.topic;
import static org.assertj.core.api.Assertions.assertThat;

class TopicResolverTest {

    private final List<com.agenda.topic.Topic> topics = List.of(
            topic(1, "BIG"),
            topic(2, "Migration Kubernetes", "k8s"),
            topic(3, "Refonte du site web"),
            topic(4, "Budget 2027"));

    @Test
    void exactNameIgnoringCaseAndAccentsIsTheExistingProject() {
        assertThat(TopicResolver.resolve("big", null, topics))
                .isEqualTo(new Resolution.Existing(topics.get(0), false));
        assertThat(TopicResolver.resolve("Refonte du SITE WÉB", null, topics))
                .isInstanceOf(Resolution.Existing.class);
    }

    @Test
    void knownAliasFindsTheProject() {
        assertThat(TopicResolver.resolve("K8S", null, topics))
                .isEqualTo(new Resolution.Existing(topics.get(1), false));
    }

    @Test
    void fillerWordsAndTyposStillMatch() {
        assertThat(TopicResolver.resolve("le projet Migration Kubernetes", null, topics))
                .isEqualTo(new Resolution.Existing(topics.get(1), false));
        assertThat(TopicResolver.resolve("Migration Kubernets", null, topics))
                .isEqualTo(new Resolution.Existing(topics.get(1), true));
    }

    @Test
    void partialNameMatchesWhenUnique() {
        assertThat(TopicResolver.resolve("site web", null, topics))
                .isEqualTo(new Resolution.Existing(topics.get(2), true));
    }

    @Test
    void unknownProjectIsCreatedWithACleanTitle() {
        assertThat(TopicResolver.resolve("le projet Zeta", null, topics))
                .isEqualTo(new Resolution.Create("Zeta"));
    }

    @Test
    void llmRecognitionIsTrustedWhenTheMentionAgrees() {
        // « kube migration » ne ressemble pas assez à un nom connu, mais le LLM l'a reconnu et la mention est proche.
        var withSummary = List.of(topic(7, "Migration Kube"), topic(8, "Autre chose"));
        assertThat(TopicResolver.resolve("migration kube", 7L, withSummary))
                .isEqualTo(new Resolution.Existing(withSummary.get(0), false));
    }

    @Test
    void llmSuggestionContradictedByTheMentionTriggersAQuestion() {
        // Le LLM dit « BIG » mais l'utilisateur parle de « Zeta » : on ne devine pas, on demande.
        var resolution = TopicResolver.resolve("Zeta", 1L, topics);
        assertThat(resolution).isInstanceOf(Resolution.Ambiguous.class);
        assertThat(((Resolution.Ambiguous) resolution).candidates()).containsExactly(topics.get(0));
    }

    @Test
    void llmIdIsAcceptedWhenTheProjectIsNotNamed() {
        assertThat(TopicResolver.resolve("", 4L, topics))
                .isEqualTo(new Resolution.Existing(topics.get(3), false));
    }

    @Test
    void twoCloseProjectsTriggerAQuestion() {
        var close = List.of(topic(1, "BIG data"), topic(2, "BIG infra"));
        var resolution = TopicResolver.resolve("big", null, close);
        assertThat(resolution).isInstanceOf(Resolution.Ambiguous.class);
        assertThat(((Resolution.Ambiguous) resolution).candidates()).containsExactlyInAnyOrderElementsOf(close);
    }

    @Test
    void exactMatchWinsOverLongerNames() {
        var close = List.of(topic(1, "BIG"), topic(2, "BIG data"));
        assertThat(TopicResolver.resolve("BIG", null, close))
                .isEqualTo(new Resolution.Existing(close.get(0), false));
    }

    @Test
    void noProjectNamedAsksAmongRecentProjects() {
        var resolution = TopicResolver.resolve(null, null, topics);
        assertThat(resolution).isInstanceOf(Resolution.Ambiguous.class);
        assertThat(((Resolution.Ambiguous) resolution).mention()).isEmpty();
    }

    @Test
    void namesAppearingInAMessageAreDetected() {
        assertThat(TopicResolver.mentionedIn("Pas de dispo de CSI pour les qualifs de BIG cette semaine", topics))
                .containsExactly(topics.get(0));
        assertThat(TopicResolver.mentionedIn("Rien à voir avec bigorneau", topics)).isEmpty();
    }
}
