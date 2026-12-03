package com.agenda.assistant;

import com.agenda.topic.Topic;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Valide contre la base de quel projet parle l'utilisateur. Le LLM propose (nom + id) ;
 * la décision finale est déterministe : projet existant, nouveau projet, ou question de clarification.
 */
final class TopicResolver {

    static final double SURE = 0.85;
    static final double MAYBE = 0.6;
    private static final int MAX_CANDIDATES = 4;

    sealed interface Resolution {
        /** @param viaAlias vrai si la mention n'est pas déjà un nom connu du projet (à mémoriser comme alias) */
        record Existing(Topic topic, boolean viaAlias) implements Resolution { }
        record Create(String title) implements Resolution { }
        record Ambiguous(String mention, List<Topic> candidates) implements Resolution { }
    }

    private record Scored(Topic topic, double score) { }

    private TopicResolver() {
    }

    static Resolution resolve(String mention, Long suggestedId, List<Topic> topics) {
        var scored = topics.stream()
                .map(t -> new Scored(t, score(mention, t)))
                .filter(s -> s.score() >= MAYBE)
                .sorted(Comparator.comparingDouble(Scored::score).reversed())
                .toList();

        // 1. Correspondance lexicale nette : la base fait foi.
        if (!scored.isEmpty()) {
            var best = scored.getFirst();
            boolean clear = best.score() >= SURE
                    && (best.score() == 1 || scored.size() == 1 || scored.get(1).score() < best.score() - 0.05);
            if (clear) return new Resolution.Existing(best.topic(), isNewAlias(mention, best.topic()));
        }

        // 2. Le LLM a reconnu un projet existant (surnom, description...) et la mention ne le contredit pas.
        var suggested = topics.stream().filter(t -> Objects.equals(t.getId(), suggestedId)).findFirst();
        boolean blank = Names.key(mention).isEmpty();
        if (suggested.isPresent() && (blank || score(mention, suggested.get()) >= MAYBE)) {
            return new Resolution.Existing(suggested.get(), !blank && isNewAlias(mention, suggested.get()));
        }

        // 3. Plusieurs pistes ou une suggestion du LLM peu étayée : on demande.
        var candidates = Stream.concat(suggested.stream(), scored.stream().map(Scored::topic))
                .distinct().limit(MAX_CANDIDATES).toList();
        if (!candidates.isEmpty()) return new Resolution.Ambiguous(mention, candidates);

        // 4. Aucun nom de projet compris : on propose les projets récents.
        if (blank) {
            var recent = topics.stream()
                    .filter(t -> t.getState().isOpen())
                    .sorted(Comparator.comparing(Topic::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                    .limit(MAX_CANDIDATES).toList();
            return new Resolution.Ambiguous("", recent);
        }

        // 5. Inconnu en base : nouveau projet.
        return new Resolution.Create(Names.title(mention));
    }

    /** Projets dont un nom apparaît littéralement dans le message (indice donné au LLM, mode hors-ligne). */
    static List<Topic> mentionedIn(String message, List<Topic> topics) {
        return topics.stream().filter(t -> t.names().anyMatch(n -> Names.appearsIn(n, message))).toList();
    }

    static double score(String mention, Topic topic) {
        return topic.names().mapToDouble(n -> Names.similarity(mention, n)).max().orElse(0);
    }

    private static boolean isNewAlias(String mention, Topic topic) {
        var key = Names.key(mention);
        return !key.isEmpty() && Names.wordCount(mention) <= 4
                && topic.names().map(Names::key).noneMatch(key::equals);
    }
}
