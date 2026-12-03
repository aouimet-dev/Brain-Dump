package com.agenda.assistant;

import com.agenda.assistant.Interpretation.Action;
import com.agenda.topic.Topic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Compréhension minimale sans LLM (Ollama arrêté) : en-têtes « PROJET - ... » et noms de projets connus. */
final class OfflineInterpreter {

    static final String REPLY = "Je n'arrive pas à joindre Ollama : j'ai noté ça simplement, sans analyse.";

    private static final String SEPARATOR = "(?:[ \\t]+[-–—][ \\t]+|[ \\t]*:[ \\t]+)(?=\\S)";
    /** En-tête en début de ligne : « ABR - ... », « PDO-SERVICES : ... ». */
    private static final Pattern HEADER = Pattern.compile(
            "^[ \\t]*(\\p{Lu}[\\p{Lu}\\p{N}_]+(?:-[\\p{Lu}\\p{N}_]+)*)" + SEPARATOR, Pattern.MULTILINE);
    private static final Set<String> NOT_PROJECTS = Set.of("NB", "PS", "FYI", "TODO", "URGENT", "ATTENTION", "NOTE", "RAPPEL");
    private static final Pattern WAITING = Pattern.compile("pas de dispo|en attente|attend|bloqu", Pattern.CASE_INSENSITIVE);
    private static final Pattern DONE = Pattern.compile("\\b(termin[ée]e?s?|fini|c'est fait|livr[ée])\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    private OfflineInterpreter() {
    }

    static Interpretation interpret(String message, List<Topic> topics) {
        var actions = new ArrayList<Action>();
        for (var block : headerBlocks(message, topics).entrySet()) {
            actions.add(classify(Action.note(block.getKey(), null, block.getValue())));
        }
        if (actions.isEmpty()) {
            for (var topic : TopicResolver.mentionedIn(message, topics)) {
                actions.add(classify(Action.note(topic.getTitle(), topic.getId(), message)));
            }
        }
        if (actions.isEmpty()) {
            actions.add(classify(Action.note("", null, message)));
        }
        return new Interpretation(REPLY, actions);
    }

    private static Action classify(Action action) {
        if (DONE.matcher(action.excerpt()).find()) return action.withKind(Interpretation.Kind.COMPLETE);
        if (WAITING.matcher(action.excerpt()).find()) return action.withState("WAITING_ON_OTHER");
        return action;
    }

    private record Header(int start, int end, String title) { }

    /** Titre → texte qui le suit jusqu'à l'en-tête suivant (un projet répété est regroupé). */
    static LinkedHashMap<String, String> headerBlocks(String message, List<Topic> topics) {
        var blocks = new LinkedHashMap<String, String>();
        String title = null;
        int contentStart = 0;
        for (var header : headers(message, topics)) {
            if (title != null) blocks.merge(title, message.substring(contentStart, header.start()).strip(), (a, b) -> a + "\n" + b);
            title = header.title();
            contentStart = header.end();
        }
        if (title != null) blocks.merge(title, message.substring(contentStart).strip(), (a, b) -> a + "\n" + b);
        return blocks;
    }

    /**
     * En-têtes en MAJUSCULES (« ABR - ... ») et en-têtes portant le nom d'un projet connu, quelle que soit
     * la casse (« ats-client : ... »), dans l'ordre du message.
     */
    private static List<Header> headers(String message, List<Topic> topics) {
        var headers = new ArrayList<Header>();
        var upper = HEADER.matcher(message);
        while (upper.find()) {
            if (NOT_PROJECTS.contains(upper.group(1))) continue;
            headers.add(new Header(upper.start(), upper.end(), upper.group(1).toUpperCase(Locale.ROOT)));
        }
        var names = topics.stream().flatMap(Topic::names).map(String::strip)
                .filter(n -> Names.normalize(n).length() >= 2).map(Pattern::quote)
                .sorted(Comparator.comparingInt(String::length).reversed()).toList();
        if (!names.isEmpty()) {
            var known = Pattern.compile("^[ \\t]*(" + String.join("|", names) + ")" + SEPARATOR,
                    Pattern.MULTILINE | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(message);
            while (known.find()) {
                int start = known.start();
                if (headers.stream().noneMatch(h -> h.start() == start)) {
                    var title = topics.stream().filter(t -> t.names().anyMatch(n -> Names.similarity(known.group(1), n) == 1))
                            .findFirst().map(Topic::getTitle).orElse(known.group(1));
                    headers.add(new Header(start, known.end(), title));
                }
            }
        }
        headers.sort(Comparator.comparingInt(Header::start));
        return headers;
    }
}
