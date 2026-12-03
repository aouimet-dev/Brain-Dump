package com.agenda.planning;

import com.agenda.topic.Effort;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicState;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Décide de l'ordre de travail, de façon déterministe et explicable : chaque point de score
 * vient avec sa raison, affichée à l'utilisateur (« Pourquoi ? »).
 */
public final class PriorityEngine {

    private PriorityEngine() {
    }

    public record Ranked(Topic topic, int score, List<String> reasons) {
    }

    public static List<Ranked> rank(Collection<Topic> topics, LocalDateTime now) {
        return topics.stream()
                .filter(t -> t.getState() == TopicState.ACTIONABLE)
                .map(t -> score(t, now))
                .sorted(Comparator.comparingInt(Ranked::score).reversed()
                        .thenComparing(r -> r.topic().getUpdatedAt(), Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    static Ranked score(Topic topic, LocalDateTime now) {
        var reasons = new ArrayList<String>();
        int score = 0;

        switch (topic.getPriority()) {
            case HIGH -> { score += 30; reasons.add("Priorité haute"); }
            case NORMAL -> score += 15;
            case LOW -> { }
        }

        if (topic.getDueOn() != null) {
            long days = ChronoUnit.DAYS.between(now.toLocalDate(), topic.getDueOn());
            if (days < 0) { score += 50; reasons.add("En retard de " + -days + " j"); }
            else if (days == 0) { score += 40; reasons.add("Échéance aujourd'hui"); }
            else if (days == 1) { score += 30; reasons.add("Échéance demain"); }
            else if (days <= 3) { score += 20; reasons.add("Échéance dans " + days + " j"); }
            else if (days <= 7) { score += 10; reasons.add("Échéance cette semaine"); }
        }

        var wake = topic.getWakeUpAt();
        if (wake != null && !wake.isAfter(now) && wake.isAfter(now.minusDays(2))) {
            score += 10;
            reasons.add("De retour d'attente");
        }

        if (topic.getEffort() == Effort.QUICK_WIN) {
            score += 8;
            reasons.add("Rapide à régler");
        }
        if (topic.getEffort() == Effort.DEEP_WORK && now.getHour() < 12) {
            score += 6;
            reasons.add("Le matin est propice au travail de fond");
        }

        if (topic.getUpdatedAt() != null) {
            long idle = ChronoUnit.DAYS.between(topic.getUpdatedAt().toLocalDate(), now.toLocalDate());
            if (idle >= 3) {
                score += (int) Math.min(idle * 2, 14);
                reasons.add("Pas touché depuis " + idle + " j");
            }
        }
        return new Ranked(topic, score, List.copyOf(reasons));
    }
}
