package com.agenda.assistant;

import com.agenda.assistant.TopicResolver.Resolution;
import org.junit.jupiter.api.Nested;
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

    /** Non-régression « ABR + ats-client » : chaque nom doit se résoudre vers son propre projet. */
    @Nested
    class SeveralProjectsInOneMessage {

        private final List<com.agenda.topic.Topic> two = List.of(topic(1, "ABR"), topic(2, "ats-client"));

        @Test
        void eachMentionResolvesToItsOwnProjectWhateverTheSpelling() {
            for (var spelling : List.of("ats-client", "ats client", "ATS-CLIENT", "Ats_Client", "le projet ats-client")) {
                assertThat(TopicResolver.resolve(spelling, null, two))
                        .as(spelling).isEqualTo(new Resolution.Existing(two.get(1), false));
            }
            for (var spelling : List.of("ABR", "abr", "Abr", "le projet ABR")) {
                assertThat(TopicResolver.resolve(spelling, null, two))
                        .as(spelling).isEqualTo(new Resolution.Existing(two.get(0), false));
            }
        }

        @Test
        void partialMentionOfAHyphenatedNameIsResolvedAndLearnedAsAlias() {
            assertThat(TopicResolver.resolve("ats", null, two))
                    .isEqualTo(new Resolution.Existing(two.get(1), true));
        }

        @Test
        void aliasesOfEachProjectAreHonouredIndependently() {
            var aliased = List.of(topic(1, "ABR", "Abri"), topic(2, "ats-client", "ATS"));
            assertThat(TopicResolver.resolve("ATS", null, aliased)).isEqualTo(new Resolution.Existing(aliased.get(1), false));
            assertThat(TopicResolver.resolve("abri", null, aliased)).isEqualTo(new Resolution.Existing(aliased.get(0), false));
        }

        @Test
        void aWrongModelIdNeverOverridesAnExactNameMatch() {
            // Le modèle confond les deux ids : la base fait foi.
            assertThat(TopicResolver.resolve("ats-client", 1L, two)).isEqualTo(new Resolution.Existing(two.get(1), false));
            assertThat(TopicResolver.resolve("ABR", 2L, two)).isEqualTo(new Resolution.Existing(two.get(0), false));
        }

        @Test
        void newProjectBesideAnExistingOneIsCreatedNotConfused() {
            var onlyAbr = List.of(topic(1, "ABR"));
            assertThat(TopicResolver.resolve("ats-client", null, onlyAbr)).isEqualTo(new Resolution.Create("Ats-client"));
            // Le modèle suggère ABR pour ats-client : on demande (jamais de fusion silencieuse).
            var doubt = TopicResolver.resolve("ats-client", 1L, onlyAbr);
            assertThat(doubt).isInstanceOf(Resolution.Ambiguous.class);
            assertThat(((Resolution.Ambiguous) doubt).candidates()).containsExactly(onlyAbr.getFirst());
        }

        @Test
        void bothProjectsInASingleMentionAreAskedAboutNotMerged() {
            // Si le modèle met les deux noms dans une seule mention, c'est ambigu : on demande.
            var resolution = TopicResolver.resolve("ABR et ats-client", null, two);
            assertThat(resolution).isInstanceOf(Resolution.Ambiguous.class);
            assertThat(((Resolution.Ambiguous) resolution).candidates()).containsExactlyInAnyOrderElementsOf(two);
        }

        @Test
        void bothNamesAreDetectedInTheSameMessage() {
            var message = "Pas de dispo de Paul pour les tests d'ABR, et le déploiement d'ats-client est bloqué par CSI";
            assertThat(TopicResolver.mentionedIn(message, two)).containsExactlyInAnyOrderElementsOf(two);
        }

        @Test
        void similarShortAcronymsAreAskedAboutRatherThanGuessed() {
            // « ABR » nouveau, « ABC » existant : jamais fusionnés automatiquement (score < SURE), question posée.
            var existing = List.of(topic(1, "ABC"), topic(2, "ats-client"));
            var resolution = TopicResolver.resolve("ABR", null, existing);
            assertThat(resolution).isInstanceOf(Resolution.Ambiguous.class);
            assertThat(((Resolution.Ambiguous) resolution).candidates()).containsExactly(existing.getFirst());
        }
    }

    @Test
    void namesAppearingInAMessageAreDetected() {
        assertThat(TopicResolver.mentionedIn("Pas de dispo de CSI pour les qualifs de BIG cette semaine", topics))
                .containsExactly(topics.get(0));
        assertThat(TopicResolver.mentionedIn("Rien à voir avec bigorneau", topics)).isEmpty();
    }
}
