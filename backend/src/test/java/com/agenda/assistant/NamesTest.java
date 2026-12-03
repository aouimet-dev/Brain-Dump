package com.agenda.assistant;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NamesTest {

    @Test
    void hyphenSpaceAndCaseAreEquivalent() {
        assertThat(Names.similarity("ats-client", "ats client")).isEqualTo(1);
        assertThat(Names.similarity("ATS-Client", "ats-client")).isEqualTo(1);
        assertThat(Names.similarity("ats_client", "ATS Client")).isEqualTo(1);
        assertThat(Names.similarity("atsclient", "ats-client")).isGreaterThanOrEqualTo(TopicResolver.SURE);
    }

    @Test
    void partOfAHyphenatedNameIsASureMatch() {
        assertThat(Names.similarity("ats", "ats-client")).isGreaterThanOrEqualTo(TopicResolver.SURE);
        assertThat(Names.similarity("le projet ats-client", "ats-client")).isEqualTo(1);
    }

    @Test
    void unrelatedProjectsDoNotLookAlike() {
        assertThat(Names.similarity("ABR", "ats-client")).isLessThan(TopicResolver.MAYBE);
        assertThat(Names.similarity("ats-client", "ABR")).isLessThan(TopicResolver.MAYBE);
        assertThat(Names.similarity("ABR", "ATS")).isLessThan(TopicResolver.MAYBE);
    }

    @Test
    void hyphenatedNameIsDetectedInAMessage() {
        assertThat(Names.appearsIn("ats-client", "Le déploiement d'ats-client est bloqué")).isTrue();
        assertThat(Names.appearsIn("ats-client", "ATS client attend Paul")).isTrue();
        assertThat(Names.appearsIn("ABR", "Pas de dispo pour abr, ni pour ats-client")).isTrue();
        assertThat(Names.appearsIn("ABR", "le cabrage du site")).isFalse();
    }

    @Test
    void wordCountIgnoresPunctuation() {
        assertThat(Names.wordCount("ats-client")).isEqualTo(2);
        assertThat(Names.wordCount("ABR")).isEqualTo(1);
    }
}
