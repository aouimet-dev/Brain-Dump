package com.agenda.assistant;

import com.agenda.assistant.Interpretation.Action;

import java.util.List;

/**
 * Question posée quand le projet visé n'est pas certain. {@code actions.getFirst()} est l'action concernée ;
 * les suivantes attendent leur tour.
 */
record Clarification(String mention, List<Option> options, List<Action> actions) {

    /** @param topicId projet existant, ou null pour créer {@code newTitle} */
    record Option(Long topicId, String label, String newTitle) { }

    String question() {
        return mention == null || mention.isBlank()
                ? "De quel projet s'agit-il ?"
                : "Quand tu dis « " + mention.strip() + " », tu parles de quel projet ?";
    }
}
