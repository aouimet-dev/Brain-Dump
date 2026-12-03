package com.agenda.assistant;

import com.agenda.assistant.Extraction.Mention;

import java.util.List;

/**
 * Ce que l'agent attend de l'utilisateur (état « en attente » du message assistant, stocké en JSON). Deux cas :
 * <ul>
 *   <li>une <b>question de projet</b> quand le projet visé n'est pas certain : {@code mentions.getFirst()} est la
 *       mention concernée (avec son extrait, issus de la passe 1), les suivantes attendent leur tour, et la
 *       passe 2 s'exécute après la réponse ;</li>
 *   <li>une <b>confirmation</b> (plus de mention à trancher, au moins une demande) : {@code requests.getFirst()}
 *       est la suppression / fusion à confirmer, les suivantes attendent leur tour. Les options sont toujours
 *       « Confirmer » (index 0) puis « Annuler » (index 1).</li>
 * </ul>
 * Les demandes qui accompagnent une question de projet sont confirmées une fois les questions épuisées.
 */
record Clarification(String mention, List<Option> options, List<Mention> mentions, List<DestructiveRequest> requests) {

    static final String CONFIRM = "Confirmer";
    static final String CANCEL = "Annuler";

    Clarification {
        mentions = mentions == null ? List.of() : mentions;
        requests = requests == null ? List.of() : requests;
    }

    Clarification(String mention, List<Option> options, List<Mention> mentions) {
        this(mention, options, mentions, List.of());
    }

    /** @param topicId projet existant, ou null pour créer {@code newTitle} */
    record Option(Long topicId, String label, String newTitle) { }

    /** Une confirmation Confirmer / Annuler pour la première demande de {@code requests}. */
    static Clarification confirmation(List<DestructiveRequest> requests) {
        // Un topicId non nul donne au bouton « Confirmer » le même style que le choix d'un projet existant.
        var options = List.of(new Option(requests.getFirst().topicId(), CONFIRM, null), new Option(null, CANCEL, null));
        return new Clarification(null, options, List.of(), requests);
    }

    /** Vrai pour une confirmation : plus aucun projet à trancher, une suppression / fusion attend. */
    boolean confirming() {
        return mentions.isEmpty() && !requests.isEmpty();
    }

    String question() {
        if (confirming()) {
            var request = requests.getFirst();
            return switch (request.kind()) {
                case DELETE -> "Tu confirmes la suppression de « " + request.title() + " » ? Ses notes seront supprimées aussi.";
                case MERGE_INTO -> "Tu confirmes la fusion de « " + request.title() + " » dans « " + request.targetTitle()
                        + " » ? Ses notes seront déplacées dans « " + request.targetTitle() + " », ses noms deviendront des alias de « "
                        + request.targetTitle() + " » et « " + request.title() + " » sera supprimé.";
            };
        }
        return mention == null || mention.isBlank()
                ? "De quel projet s'agit-il ?"
                : "Quand tu dis « " + mention.strip() + " », tu parles de quel projet ?";
    }
}
