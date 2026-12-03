package com.agenda.assistant;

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
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Applique l'{@link Operation} comprise par l'agent à un projet. Pur (aucun accès base) : la logique métier est ici.
 * Le LLM propose, ce code valide : valeurs illisibles ignorées, cohérence état ↔ attente ↔ réveil.
 */
final class TopicUpdater {

    static final int DEFAULT_WAIT_DAYS = 3;
    static final LocalTime MORNING = LocalTime.of(9, 0);
    /** « En attente de moi » n'est pas une attente : c'est à l'utilisateur d'agir. */
    private static final Set<String> SELF = Set.of("moi", "me", "toi", "utilisateur", "l utilisateur", "user", "je", "nous");
    private static final int MAX_ALIAS_WORDS = 4;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.CANADA_FRENCH);

    private TopicUpdater() {
    }

    /** Ce qui a été posé (SET), effacé (CLEAR), renommé ou réaliasé : sert à choisir le type de {@link Change}. */
    private static final class Tally {
        boolean set, cleared, renamed, aliased;
    }

    /** @throws IllegalArgumentException pour DELETE / MERGE_INTO : ils ne s'appliquent jamais ici (confirmation requise). */
    static Change apply(Topic topic, Operation op, boolean created, LocalDateTime now) {
        var today = now.toLocalDate();
        return switch (op.parsedKind()) {
            case COMPLETE -> {
                topic.setState(TopicState.DONE);
                yield change(topic, Change.Kind.COMPLETED, "Terminé");
            }
            case POSTPONE -> {
                var wake = op.wakeUpDate().setValue().flatMap(v -> futureDate(v, today)).orElse(today.plusDays(1)).atTime(MORNING);
                topic.park(TopicState.SNOOZED, topic.getWaitingOn(), wake);
                yield change(topic, Change.Kind.POSTPONED, "Reporté au " + format(wake.toLocalDate()));
            }
            case UPDATE, RENAME, REOPEN -> edit(topic, op, created, now);
            case DELETE, MERGE_INTO -> throw new IllegalArgumentException(
                    op.parsedKind() + " exige une confirmation : il ne s'applique jamais directement");
        };
    }

    private static Change edit(Topic topic, Operation op, boolean created, LocalDateTime now) {
        var today = now.toLocalDate();
        var details = new ArrayList<String>();
        var tally = new Tally();
        var previousState = topic.getState();

        op.title().setValue().ifPresent(title -> tally.renamed = rename(topic, title, details));

        edit(op.summary(), Optional::of, topic::setCurrentSummary, null, _ -> Optional.empty(), "Résumé effacé", tally, details);
        edit(op.nextStep(), Optional::of, topic::setNextStep, null,
                step -> Optional.of("Prochaine étape : " + step), "Prochaine étape effacée", tally, details);
        edit(op.priority(), v -> Enums.parse(Priority.class, v), topic::setPriority, Priority.NORMAL,
                p -> p == Priority.NORMAL ? Optional.empty() : Optional.of(p == Priority.HIGH ? "Priorité haute" : "Priorité basse"),
                "Priorité normale", tally, details);
        edit(op.effort(), v -> Enums.parse(Effort.class, v), topic::setEffort, Effort.UNKNOWN,
                _ -> Optional.empty(), "Effort retiré", tally, details);
        edit(op.dueDate(), TopicUpdater::date, topic::setDueOn, null,
                due -> Optional.of("Échéance " + format(due)), "Échéance retirée", tally, details);

        for (var alias : op.addAliases()) {
            if (addAlias(topic, alias)) {
                details.add("Alias : " + alias.strip());
                tally.aliased = true;
            }
        }
        for (var alias : op.removeAliases()) {
            if (removeAlias(topic, alias)) {
                details.add("Alias retiré : " + alias.strip());
                tally.aliased = true;
            }
        }

        // État, attente et réveil : cohérents entre eux.
        var waitValue = op.waitingOn().setValue();
        var waitingOn = waitValue.filter(w -> !SELF.contains(Names.normalize(w)));
        var selfWait = waitValue.isPresent() && waitingOn.isEmpty();
        var waitClear = op.waitingOn().isClear();
        var wakeSet = op.wakeUpDate().setValue().flatMap(v -> futureDate(v, today));
        var wakeClear = op.wakeUpDate().isClear();

        var explicitState = op.state().setValue().flatMap(v -> Enums.parse(TopicState.class, v));
        // Une nouvelle info sur un projet terminé le rouvre ; de simples métadonnées (titre, alias, échéance…) non.
        var reopens = previousState == TopicState.DONE
                && (op.parsedKind() == Operation.Kind.REOPEN || !op.hasChange() || op.touchesWork());
        var state = explicitState
                .map(s -> selfWait && s == TopicState.WAITING_ON_OTHER ? TopicState.ACTIONABLE : s)
                .or(() -> waitingOn.map(_ -> TopicState.WAITING_ON_OTHER))
                .or(() -> (waitClear || selfWait) && previousState == TopicState.WAITING_ON_OTHER
                        ? Optional.of(TopicState.ACTIONABLE) : Optional.empty())
                .or(() -> reopens ? Optional.of(TopicState.ACTIONABLE) : Optional.empty());

        Change.Kind stateKind = null;
        switch (state.orElse(null)) {
            case WAITING_ON_OTHER, SNOOZED -> {
                var kept = previousState.isParked() && topic.getWakeUpAt() != null && topic.getWakeUpAt().isAfter(now)
                        ? topic.getWakeUpAt() : null;
                var wake = wakeSet.map(d -> d.atTime(MORNING))
                        .orElseGet(() -> wakeClear ? null : kept != null ? kept : today.plusDays(DEFAULT_WAIT_DAYS).atTime(MORNING));
                topic.park(state.get(), waitingOn.orElseGet(() -> waitClear ? null : topic.getWaitingOn()), wake);
                var label = state.get() == TopicState.SNOOZED ? "Reporté"
                        : waitingOn.map(w -> "En attente de " + w).orElse("En attente");
                details.addFirst(label + (wake == null ? "" : " · je te le ramène le " + format(wake.toLocalDate())));
                if (!created) stateKind = state.get() == TopicState.SNOOZED ? Change.Kind.POSTPONED : Change.Kind.WAITING;
            }
            case ACTIONABLE -> {
                topic.activate();
                if (wakeClear) topic.setWakeUpAt(null);
                if (waitClear && previousState == TopicState.WAITING_ON_OTHER) {
                    details.add("Plus en attente");
                    tally.cleared = true;
                }
                if (previousState == TopicState.DONE && !created) stateKind = Change.Kind.REOPENED;
            }
            case DONE -> {
                topic.setState(TopicState.DONE);
                stateKind = Change.Kind.COMPLETED;
            }
            case null -> {
                if (wakeClear) {
                    topic.setWakeUpAt(null);
                    details.add("Date de retour retirée");
                    tally.cleared = true;
                } else if (wakeSet.isPresent() && previousState.isParked()) {
                    topic.setWakeUpAt(wakeSet.get().atTime(MORNING));
                    details.add("Retour le " + format(wakeSet.get()));
                    tally.set = true;
                }
                if (waitClear) {
                    topic.setWaitingOn(null);
                    details.add("Plus en attente");
                    tally.cleared = true;
                }
            }
        }

        var kind = stateKind != null ? stateKind
                : created ? Change.Kind.CREATED
                : tally.renamed ? Change.Kind.RENAMED
                : tally.cleared && !tally.set ? Change.Kind.CLEARED
                : tally.aliased && !tally.set && !tally.cleared ? Change.Kind.ALIASED
                : Change.Kind.UPDATED;
        var detail = details.isEmpty() ? (created ? "Nouveau projet" : "Mis à jour") : String.join(" · ", details);
        return change(topic, kind, detail);
    }

    /** SET (valeur lisible) → setter(valeur) ; CLEAR → setter(onClear) ; UNCHANGED ou valeur illisible → rien. */
    private static <T> void edit(Operation.Field field, Function<String, Optional<T>> parser, Consumer<T> setter, T onClear,
                                 Function<T, Optional<String>> setDetail, String clearDetail, Tally tally, List<String> details) {
        var parsed = field.setValue().flatMap(parser);
        if (parsed.isPresent()) {
            setter.accept(parsed.get());
            tally.set = true;
            setDetail.apply(parsed.get()).ifPresent(details::add);
        } else if (field.isClear()) {
            setter.accept(onClear);
            tally.cleared = true;
            details.add(clearDetail);
        }
    }

    /** Le nouveau titre remplace l'ancien, qui reste reconnu comme alias. Vrai si le titre a changé. */
    private static boolean rename(Topic topic, String newTitle, List<String> details) {
        var old = topic.getTitle();
        if (newTitle.equals(old) || Names.key(newTitle).isEmpty()) return false;
        var oldKey = Names.key(old);
        var newKey = Names.key(newTitle);
        topic.setTitle(newTitle);
        topic.removeAliasIf(a -> Names.key(a).equals(newKey));
        if (!oldKey.equals(newKey) && topic.aliases().stream().map(Names::key).noneMatch(oldKey::equals)) {
            topic.addAlias(old);
        }
        details.add("Renommé : " + old + " → " + newTitle);
        return true;
    }

    private static boolean addAlias(Topic topic, String alias) {
        var key = Names.key(alias);
        if (key.isEmpty() || Names.wordCount(alias) > MAX_ALIAS_WORDS
                || topic.names().map(Names::key).anyMatch(key::equals)) {
            return false;
        }
        topic.addAlias(alias.strip());
        return true;
    }

    /** Le titre ne se retire pas (il faut renommer) : seuls les alias sont concernés. */
    private static boolean removeAlias(Topic topic, String alias) {
        var key = Names.key(alias);
        var before = topic.aliases().size();
        topic.removeAliasIf(a -> Names.key(a).equals(key));
        return topic.aliases().size() < before;
    }

    private static Change change(Topic topic, Change.Kind kind, String detail) {
        return new Change(topic.getId(), topic.getTitle(), kind, detail);
    }

    static String format(LocalDate date) {
        return DAY.format(date);
    }

    /** Accepte « 2026-12-07 » ou « 2026-12-07T09:00:00 ». */
    static Optional<LocalDate> date(String value) {
        return Optional.ofNullable(value).map(String::strip).filter(v -> !v.isEmpty()).flatMap(v -> {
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
