package com.agenda.assistant;

import com.agenda.assistant.Interpretation.Action;
import com.agenda.topic.Effort;
import com.agenda.topic.Priority;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicState;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** Applique une action comprise par l'agent à un projet. Pur (aucun accès base) : la logique métier est ici. */
final class TopicUpdater {

    static final int DEFAULT_WAIT_DAYS = 3;
    static final LocalTime MORNING = LocalTime.of(9, 0);
    /** « En attente de moi » n'est pas une attente : c'est à l'utilisateur d'agir. */
    private static final Set<String> SELF = Set.of("moi", "me", "toi", "utilisateur", "l utilisateur", "user", "je", "nous");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.CANADA_FRENCH);

    private TopicUpdater() {
    }

    static Change apply(Topic topic, Action action, boolean created, LocalDateTime now) {
        var today = now.toLocalDate();
        return switch (action.parsedKind()) {
            case COMPLETE -> {
                topic.setState(TopicState.DONE);
                yield change(topic, Change.Kind.COMPLETED, "Terminé");
            }
            case POSTPONE -> {
                var wake = futureDate(action.wakeUpDate(), today).orElse(today.plusDays(1)).atTime(MORNING);
                topic.park(TopicState.SNOOZED, topic.getWaitingOn(), wake);
                yield change(topic, Change.Kind.POSTPONED, "Reporté au " + format(wake.toLocalDate()));
            }
            case NOTE -> note(topic, action, created, today);
        };
    }

    private static Change note(Topic topic, Action action, boolean created, LocalDate today) {
        var details = new ArrayList<String>();
        var previousState = topic.getState();

        text(action.summary()).ifPresent(topic::setCurrentSummary);
        text(action.nextStep()).ifPresent(step -> {
            topic.setNextStep(step);
            details.add("Prochaine étape : " + step);
        });
        Enums.parse(Priority.class, action.priority()).ifPresent(p -> {
            topic.setPriority(p);
            if (p != Priority.NORMAL) details.add(p == Priority.HIGH ? "Priorité haute" : "Priorité basse");
        });
        Enums.parse(Effort.class, action.effort()).ifPresent(topic::setEffort);
        date(action.dueDate()).ifPresent(due -> {
            topic.setDueOn(due);
            details.add("Échéance " + format(due));
        });

        var waitingOn = text(action.waitingOn()).filter(w -> !SELF.contains(Names.normalize(w)));
        var selfWait = text(action.waitingOn()).isPresent() && waitingOn.isEmpty();
        var state = Enums.parse(TopicState.class, action.state())
                .map(s -> selfWait && s == TopicState.WAITING_ON_OTHER ? TopicState.ACTIONABLE : s)
                .or(() -> waitingOn.map(_ -> TopicState.WAITING_ON_OTHER))
                // Une nouvelle info sur un projet terminé le rouvre.
                .or(() -> previousState == TopicState.DONE ? Optional.of(TopicState.ACTIONABLE) : Optional.empty());

        var kind = created ? Change.Kind.CREATED : Change.Kind.UPDATED;
        switch (state.orElse(null)) {
            case WAITING_ON_OTHER, SNOOZED -> {
                var wake = futureDate(action.wakeUpDate(), today).orElse(today.plusDays(DEFAULT_WAIT_DAYS)).atTime(MORNING);
                topic.park(state.get(), waitingOn.orElse(topic.getWaitingOn()), wake);
                details.addFirst(waitingOn.map(w -> "En attente de " + w).orElse("En attente")
                        + " · je te le ramène le " + format(wake.toLocalDate()));
                if (!created) kind = Change.Kind.WAITING;
            }
            case ACTIONABLE -> {
                topic.activate();
                if (previousState == TopicState.DONE && !created) kind = Change.Kind.REOPENED;
            }
            case DONE -> {
                topic.setState(TopicState.DONE);
                kind = Change.Kind.COMPLETED;
            }
            case null -> { }
        }

        var detail = details.isEmpty() ? (created ? "Nouveau projet" : "Mis à jour") : String.join(" · ", details);
        return change(topic, kind, detail);
    }

    private static Change change(Topic topic, Change.Kind kind, String detail) {
        return new Change(topic.getId(), topic.getTitle(), kind, detail);
    }

    static String format(LocalDate date) {
        return DAY.format(date);
    }

    private static Optional<String> text(String value) {
        return Optional.ofNullable(value).map(String::strip).filter(s -> !s.isEmpty() && !s.equalsIgnoreCase("null"));
    }

    /** Accepte « 2026-12-07 » ou « 2026-12-07T09:00:00 ». */
    static Optional<LocalDate> date(String value) {
        return text(value).flatMap(v -> {
            try {
                return Optional.of(LocalDate.parse(v.length() > 10 ? v.substring(0, 10) : v));
            } catch (DateTimeParseException _) {
                return Optional.empty();
            }
        });
    }

    private static Optional<LocalDate> futureDate(String value, LocalDate today) {
        return date(value).filter(d -> d.isAfter(today));
    }
}
