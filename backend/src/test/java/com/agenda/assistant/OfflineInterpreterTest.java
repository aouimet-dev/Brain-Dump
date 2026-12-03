package com.agenda.assistant;

import org.junit.jupiter.api.Test;

import java.util.List;

import static com.agenda.TestTopics.topic;
import static org.assertj.core.api.Assertions.assertThat;

class OfflineInterpreterTest {

    @Test
    void headersSplitTheMessageIntoIsolatedProjects() {
        var result = OfflineInterpreter.interpret("""
                ABR - PR à relire
                KIT : pas de dispo de Paul avant lundi
                NB: rien
                ABR - et merger""", List.of());

        assertThat(result.actions()).hasSize(2);
        var abr = result.actions().get(0);
        var kit = result.actions().get(1);
        assertThat(abr.project()).isEqualTo("ABR");
        assertThat(abr.excerpt()).contains("PR à relire", "et merger").doesNotContain("Paul");
        assertThat(kit.excerpt()).contains("Paul").doesNotContain("PR");
        assertThat(kit.state()).isEqualTo("WAITING_ON_OTHER");
    }

    @Test
    void lowercaseHyphenatedKnownProjectIsAHeaderToo() {
        var result = OfflineInterpreter.interpret("""
                ABR - relire la PR
                ats-client : pas de dispo de CSI""", List.of(topic(2, "ats-client")));

        assertThat(result.actions()).hasSize(2);
        var abr = result.actions().get(0);
        var ats = result.actions().get(1);
        assertThat(abr.project()).isEqualTo("ABR");
        assertThat(abr.excerpt()).isEqualTo("relire la PR");
        assertThat(ats.project()).isEqualTo("ats-client");
        assertThat(ats.excerpt()).isEqualTo("pas de dispo de CSI");
        assertThat(ats.state()).isEqualTo("WAITING_ON_OTHER");
    }

    @Test
    void lowercaseWordsThatAreNotProjectsAreNotHeaders() {
        var result = OfflineInterpreter.interpret("""
                ABR - relire la PR
                bref : rien d'autre""", List.of(topic(2, "ats-client")));

        assertThat(result.actions()).singleElement().satisfies(a -> assertThat(a.excerpt()).contains("relire", "bref"));
    }

    @Test
    void knownProjectNamesAreRecognised() {
        var big = topic(3, "BIG");
        var result = OfflineInterpreter.interpret("j'ai terminé les qualifs de big", List.of(big, topic(4, "Autre")));

        assertThat(result.actions()).singleElement().satisfies(a -> {
            assertThat(a.topicId()).isEqualTo(3L);
            assertThat(a.parsedKind()).isEqualTo(Interpretation.Kind.COMPLETE);
        });
    }

    @Test
    void unknownProjectLeavesItToTheResolverToAsk() {
        var result = OfflineInterpreter.interpret("appeler le garage", List.of(topic(1, "BIG")));
        assertThat(result.actions()).singleElement().satisfies(a -> assertThat(a.project()).isEmpty());
        assertThat(result.reply()).isEqualTo(OfflineInterpreter.REPLY);
    }
}
