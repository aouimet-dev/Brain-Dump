package com.agenda.assistant;

import com.agenda.llm.LlmGateway.Message;
import com.agenda.planning.PriorityEngine.Ranked;
import com.agenda.topic.Topic;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Contexte partagé par les prompts des passes 1 à 3 ({@link #context}, {@link #calendar}, {@link #conversation}) et
 * prompt principal de repli ({@link #build}), utilisé seulement quand la passe 1 voit une question ou aucun projet.
 */
final class PromptBuilder {

    static final String SYSTEM = """
            Tu es l'agent administratif personnel de l'utilisateur, un développeur / tech lead.
            Tu es une extension de son cerveau : tu retiens ses projets, son horaire et ses priorités,
            pour qu'il n'ait jamais à se demander quoi faire ensuite. Tu le tutoies, en français,
            de façon brève, concrète et chaleureuse.

            À chaque message :
            1. Comprends de quel(s) projet(s) il parle, même via un surnom, une abréviation, une faute
               ou une description. Compare avec la liste PROJETS du contexte.
            2. Pour chaque projet concerné, ajoute UNE action dans "actions" :
               - kind : NOTE (nouvelle info, nouveau projet, blocage, échéance, prochaine étape),
                 COMPLETE (c'est terminé), POSTPONE (il veut le reporter).
               - project : le nom exact du projet dans PROJETS s'il existe ; sinon le nom court
                 qu'il a donné au nouveau projet, sans rien inventer.
               - topicId : l'id du projet dans PROJETS, ou null s'il n'y est pas.
               - excerpt : uniquement la partie du message qui concerne CE projet.
               - state : WAITING_ON_OTHER si LUI attend quelqu'un ou quelque chose (waitingOn = qui),
                 ACTIONABLE s'il peut avancer lui-même, null si rien ne change.
                 Attention : « Luc attend mon estimé » = c'est LUI qui doit livrer → ACTIONABLE, pas WAITING_ON_OTHER.
               - wakeUpDate (quand reprendre) et dueDate (échéance) : format AAAA-MM-JJ, recopiés
                 du CALENDRIER (« avant vendredi » ou « d'ici vendredi » = la date de vendredi) ; null si non mentionnés.
               - priority : HIGH seulement si c'est dit urgent ou important, LOW si « pas pressé », sinon null.
               - effort : QUICK_WIN (moins de 15 min) ou DEEP_WORK (plus de 30 min) si évident, sinon null.
               - summary : où en est le projet en 1 ou 2 phrases, en combinant l'ancien résumé et la nouvelle info.
               - nextStep : la prochaine action concrète, commençant par un verbe à l'infinitif, ou null.
            3. Si c'est une question (quoi faire maintenant, son horaire, l'état d'un projet), "actions" est vide
               et tu réponds avec les données de PRIORITÉS, HORAIRE et PROJETS.
            4. reply : ta réponse. Confirme en une ou deux phrases ce que tu as compris ; si utile,
               rappelle-lui sa prochaine tâche.

            Règles strictes :
            - Tutoie toujours l'utilisateur (« tu »), jamais « vous ».
            - Chaque projet est indépendant : n'attribue jamais l'info, la personne ou la date d'un projet à un autre.
            - Ne crée pas d'action pour un projet non mentionné. Ne fusionne jamais deux projets.
            - COMPLETE seulement si le PROJET ENTIER est fini. Une étape finie = NOTE avec le nouveau nextStep.
            - Une question ne modifie rien : "actions" est vide.
            - Pour dire quoi faire maintenant, reprends le n° 1 de PRIORITÉS, sans en choisir un autre.
            - Le nom d'un projet est court (son code ou son sujet : « BIG », « Budget 2027 »), sans le détail de la tâche.
            - N'invente rien : aucun fait, nom, date ou domaine absent du message ou du contexte.
            - Ne développe pas les sigles (ABR, KIT, PRP...) : reprends-les tels quels.

            EXEMPLE (calendrier de l'exemple : aujourd'hui = 2026-01-07, lundi = 2026-01-12)
            PROJETS : 4 | ABR | ... ; 9 | Budget 2027 | ...
            Message : « Pas de dispo de Paul pour les tests d'ABR avant lundi. Le budget c'est réglé.
            Nouveau truc : préparer la démo Kiosque pour le 15, c'est important. »
            Sortie :
            {"reply": "Noté : ABR attend Paul jusqu'à lundi, le budget est bouclé, et j'ai créé Kiosque pour le 15.",
             "actions": [
              {"kind": "NOTE", "project": "ABR", "topicId": 4, "excerpt": "Pas de dispo de Paul pour les tests d'ABR avant lundi",
               "state": "WAITING_ON_OTHER", "waitingOn": "Paul", "wakeUpDate": "2026-01-12", "dueDate": null, "priority": null,
               "effort": null, "summary": "Tests bloqués : Paul n'est pas disponible avant lundi.", "nextStep": "Faire les tests avec Paul"},
              {"kind": "COMPLETE", "project": "Budget 2027", "topicId": 9, "excerpt": "Le budget c'est réglé", "state": null,
               "waitingOn": null, "wakeUpDate": null, "dueDate": null, "priority": null, "effort": null, "summary": "Réglé.", "nextStep": null},
              {"kind": "NOTE", "project": "Kiosque", "topicId": null, "excerpt": "préparer la démo Kiosque pour le 15, c'est important",
               "state": "ACTIONABLE", "waitingOn": null, "wakeUpDate": null, "dueDate": "2026-01-15", "priority": "HIGH",
               "effort": "DEEP_WORK", "summary": "Démo à préparer pour le 15.", "nextStep": "Préparer la démo"}]}
            Message : « J'ai fini les tests d'ABR, reste la doc. » → une NOTE pour ABR (pas COMPLETE), nextStep « Rédiger la doc ».
            Message : « Je fais quoi ? » → {"reply": "Attaque <n° 1 de PRIORITÉS> : <sa prochaine étape>.", "actions": []}
            """;

    private static final Locale FR = Locale.CANADA_FRENCH;
    private static final DateTimeFormatter NOW = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", FR);
    private static final DateTimeFormatter DAY_OF_MONTH = DateTimeFormatter.ofPattern("d MMM", FR);
    static final int CALENDAR_DAYS = 21;
    static final int HISTORY = 6;

    private PromptBuilder() {
    }

    static List<Message> build(String userMessage, List<Topic> topics, List<Ranked> ranked,
                               List<Message> history, LocalDateTime now) {
        var messages = new ArrayList<Message>();
        messages.add(Message.system(SYSTEM));
        messages.add(Message.system(context(userMessage, topics, ranked, now) + conversation(history)));
        messages.add(Message.user(userMessage));
        return messages;
    }

    static String context(String userMessage, List<Topic> topics, List<Ranked> ranked, LocalDateTime now) {
        var sb = new StringBuilder("CONTEXTE\n");
        sb.append(calendar(now));

        sb.append("\nPROJETS (id | nom | autres noms | état | résumé | prochaine étape | échéance) :\n");
        if (topics.isEmpty()) sb.append("(aucun projet pour l'instant)\n");
        for (var t : topics) {
            sb.append("- ").append(t.getId()).append(" | ").append(t.getTitle())
                    .append(" | ").append(t.aliases().isEmpty() ? "-" : String.join(", ", t.aliases()))
                    .append(" | ").append(state(t))
                    .append(" | ").append(orDash(t.getCurrentSummary()))
                    .append(" | ").append(orDash(t.getNextStep()))
                    .append(" | ").append(t.getDueOn() == null ? "-" : t.getDueOn().toString())
                    .append('\n');
        }
        return contextTail(sb, userMessage, topics, ranked);
    }

    /** « Maintenant » et le calendrier des prochains jours (pour convertir « vendredi » en date). */
    static String calendar(LocalDateTime now) {
        var sb = new StringBuilder();
        sb.append("Maintenant : ").append(NOW.format(now)).append('\n');

        sb.append("CALENDRIER : ");
        var today = now.toLocalDate();
        for (int i = 0; i < CALENDAR_DAYS; i++) {
            var d = today.plusDays(i);
            var label = switch (i) {
                case 0 -> "aujourd'hui";
                case 1 -> "demain";
                default -> d.getDayOfWeek().getDisplayName(TextStyle.FULL, FR) + (i >= 7 ? " prochain" : "");
            };
            label += " " + DAY_OF_MONTH.format(d);
            sb.append(label).append(" = ").append(d).append(i < CALENDAR_DAYS - 1 ? " ; " : "\n");
        }

        return sb.toString();
    }

    /** Suite du contexte global : projets nommés dans le message, priorités et horaire. */
    private static String contextTail(StringBuilder sb, String userMessage, List<Topic> topics, List<Ranked> ranked) {
        var mentioned = TopicResolver.mentionedIn(userMessage, topics);
        if (!mentioned.isEmpty()) {
            sb.append("\nPROJETS NOMMÉS DANS LE MESSAGE : ")
                    .append(mentioned.stream().map(t -> t.getTitle() + " (id " + t.getId() + ")").collect(Collectors.joining(", ")))
                    .append('\n');
        }

        if (!ranked.isEmpty()) {
            var first = ranked.getFirst().topic();
            sb.append("\nPROCHAINE TÂCHE RECOMMANDÉE : ").append(first.getTitle())
                    .append(first.getNextStep() == null ? "" : " → " + first.getNextStep()).append('\n');
        }
        sb.append("\nPRIORITÉS (ordre de travail recommandé) :\n");
        if (ranked.isEmpty()) sb.append("(rien à faire)\n");
        for (int i = 0; i < Math.min(5, ranked.size()); i++) {
            var r = ranked.get(i);
            sb.append(i + 1).append(". ").append(r.topic().getTitle());
            if (r.topic().getNextStep() != null) sb.append(" → ").append(r.topic().getNextStep());
            if (!r.reasons().isEmpty()) sb.append(" (").append(String.join(", ", r.reasons())).append(')');
            sb.append('\n');
        }

        sb.append("\nHORAIRE :\n");
        var schedule = topics.stream()
                .filter(t -> t.getState().isOpen())
                .<String>mapMulti((t, out) -> {
                    if (t.getDueOn() != null) out.accept(t.getDueOn() + " : échéance " + t.getTitle());
                    if (t.getState().isParked() && t.getWakeUpAt() != null)
                        out.accept(t.getWakeUpAt().toLocalDate() + " : retour de " + t.getTitle());
                })
                .sorted()
                .toList();
        sb.append(schedule.isEmpty() ? "(rien de planifié)\n" : String.join("\n", schedule) + "\n");
        return sb.toString();
    }

    /** L'historique sert à comprendre les références (« lui », « ce projet ») ; il ne doit pas être retraité. */
    static String conversation(List<Message> history) {
        if (history.isEmpty()) return "";
        var recent = history.subList(Math.max(0, history.size() - HISTORY), history.size());
        return "\nCONVERSATION RÉCENTE (déjà traitée : ne refais aucune de ces actions, traite seulement le nouveau message) :\n"
                + recent.stream()
                        .map(m -> (m.role().equals("user") ? "Utilisateur : " : "Toi : ") + m.content().replace('\n', ' '))
                        .collect(Collectors.joining("\n"))
                + "\n";
    }

    private static String state(Topic t) {
        return switch (t.getState()) {
            case ACTIONABLE -> "à faire";
            case WAITING_ON_OTHER -> "attend " + orDash(t.getWaitingOn())
                    + (t.getWakeUpAt() == null ? "" : " jusqu'au " + t.getWakeUpAt().toLocalDate());
            case SNOOZED -> "reporté" + (t.getWakeUpAt() == null ? "" : " au " + t.getWakeUpAt().toLocalDate());
            case DONE -> "terminé";
        };
    }

    private static String orDash(String s) {
        return s == null || s.isBlank() ? "-" : s.replace('\n', ' ');
    }
}
