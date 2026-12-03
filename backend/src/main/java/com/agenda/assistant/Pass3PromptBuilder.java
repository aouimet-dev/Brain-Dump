package com.agenda.assistant;

import com.agenda.llm.LlmGateway.Message;
import com.agenda.planning.PriorityEngine.Ranked;
import com.agenda.topic.Topic;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Construit la conversation de la passe 3 : la réponse finale en texte libre, rédigée APRÈS l'application des
 * changements. Le modèle ne décide plus rien : il raconte ce qui a réellement été fait (liste des {@link Change})
 * et, si utile, rappelle la prochaine tâche.
 */
final class Pass3PromptBuilder {

    static final String SYSTEM = """
            Tu es l'agent administratif personnel de l'utilisateur, un développeur / tech lead.
            Tu rédiges ta réponse FINALE à son dernier message. Les changements sont DÉJÀ appliqués en base :
            tu ne modifies plus rien, tu les lui annonces.

            Règles strictes :
            - Tutoie toujours l'utilisateur (« tu »), jamais « vous ». En français, bref (une à trois phrases), concret, chaleureux.
            - Base-toi uniquement sur CHANGEMENTS APPLIQUÉS : ne dis jamais avoir fait autre chose, n'invente rien.
              Si la liste est vide, rien n'a été modifié : ne prétends pas le contraire.
            - Si le message est une question (quoi faire maintenant, son horaire, l'état d'un projet), réponds avec
              PRIORITÉS, HORAIRE et PROJETS ; pour dire quoi faire maintenant, reprends le n° 1 de PRIORITÉS.
            - Si des changements ont été appliqués et qu'une PROCHAINE TÂCHE RECOMMANDÉE existe, termine en une phrase
              par cette tâche. Sinon, ne parle pas de prochaine tâche.
            - Ne développe pas les sigles (ABR, KIT, PRP...) : reprends-les tels quels.
            - Texte simple : pas de JSON, pas de titres, pas de liste à puces.
            """;

    private Pass3PromptBuilder() {
    }

    /** @param topics les projets APRÈS application des changements ; {@code ranked} leur classement */
    static List<Message> build(String userMessage, List<Change> changes, List<Topic> topics, List<Ranked> ranked,
                               List<Message> history, LocalDateTime now) {
        var messages = new ArrayList<Message>();
        messages.add(Message.system(SYSTEM));
        messages.add(Message.system(PromptBuilder.context(userMessage, topics, ranked, now)
                + "\n" + applied(changes) + PromptBuilder.conversation(history)));
        messages.add(Message.user(userMessage));
        return messages;
    }

    static String applied(List<Change> changes) {
        var sb = new StringBuilder("CHANGEMENTS APPLIQUÉS :\n");
        if (changes.isEmpty()) sb.append("(aucun : rien n'a été modifié)\n");
        for (var c : changes) {
            sb.append("- ").append(c.title()).append(" : ").append(c.kind());
            if (c.detail() != null && !c.detail().isBlank()) sb.append(" — ").append(c.detail().replace('\n', ' '));
            sb.append('\n');
        }
        return sb.toString();
    }
}
