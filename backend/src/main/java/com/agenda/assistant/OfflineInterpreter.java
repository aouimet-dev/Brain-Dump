package com.agenda.assistant;

import com.agenda.assistant.Interpretation.Action;
import com.agenda.topic.Topic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Compréhension minimale sans LLM (Ollama arrêté) : en-têtes « PROJET - ... » et noms de projets connus. */
final class OfflineInterpreter {

    static final String REPLY = "Je n'arrive pas à joindre Ollama : j'ai noté ça simplement, sans analyse.";

    /** En-tête en début de ligne : « ABR - ... », « PDO-SERVICES : ... ». */
    private static final Pattern HEADER = Pattern.compile(
            "^[ \\t]*(\\p{Lu}[\\p{Lu}\\p{N}_]+(?:-[\\p{Lu}\\p{N}_]+)*)(?:[ \\t]+[-–—][ \\t]+|[ \\t]*:[ \\t]+)(?=\\S)",
            Pattern.MULTILINE);
    private static final Set<String> NOT_PROJECTS = Set.of("NB", "PS", "FYI", "TODO", "URGENT", "ATTENTION", "NOTE", "RAPPEL");
    private static final Pattern WAITING = Pattern.compile("pas de dispo|en attente|attend|bloqu", Pattern.CASE_INSENSITIVE);
    private static final Pattern DONE = Pattern.compile("\\b(termin[ée]e?s?|fini|c'est fait|livr[ée])\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    private OfflineInterpreter() {
    }

    static Interpretation interpret(String message, List<Topic> topics) {
        var actions = new ArrayList<Action>();
        for (var block : headerBlocks(message).entrySet()) {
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

    /** Titre → texte qui le suit jusqu'à l'en-tête suivant (un projet répété est regroupé). */
    static LinkedHashMap<String, String> headerBlocks(String message) {
        var blocks = new LinkedHashMap<String, String>();
        var matcher = HEADER.matcher(message);
        String title = null;
        int contentStart = 0;
        while (matcher.find()) {
            if (NOT_PROJECTS.contains(matcher.group(1))) continue;
            if (title != null) blocks.merge(title, message.substring(contentStart, matcher.start()).strip(), (a, b) -> a + "\n" + b);
            title = matcher.group(1).toUpperCase(Locale.ROOT);
            contentStart = matcher.end();
        }
        if (title != null) blocks.merge(title, message.substring(contentStart).strip(), (a, b) -> a + "\n" + b);
        return blocks;
    }
}
