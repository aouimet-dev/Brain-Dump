package com.agenda.assistant;

import com.agenda.llm.LlmGateway.Message;
import com.agenda.planning.PriorityEngine.Ranked;
import com.agenda.topic.Topic;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Construit la conversation de la passe 1 : identifier tous les projets mentionnés dans le message.
 *
 * <p>Rôle unique : extraire <em>de quels projets parle-t-il</em> et l'extrait propre à chacun.
 * Ne développe pas les sigles. Ne décide pas <em>ce qui change</em> (c'est la passe 2).
 */
final class Pass1PromptBuilder {

    static final String SYSTEM = """
            Tu es un extracteur de projets. Ton seul rôle : identifier tous les projets mentionnés
            dans le message de l'utilisateur et extraire la partie du message qui concerne chacun.

            Règles strictes :
            - Ne développe jamais les sigles (ABR, KIT, PRP…) : reprends-les tels quels.
            - Ne fusionne jamais deux projets distincts en un seul.
            - N'invente rien : ne mentionne que des projets réellement nommés ou décrits dans le message.
            - Si le message est une question (« je fais quoi ? », « où en est X ? »), mets question=true et mentions=[].
            - Si un projet n'est pas dans PROJETS, suggestedTopicId doit être null.
            - relation : mets "MERGE_INTO:<nom cible>" seulement si le message dit explicitement qu'un projet
              est absorbé par un autre (ex. « ABR fait maintenant partie de ats-client ») ; sinon null.
            - excerpt : uniquement les mots du message qui concernent CE projet, sans les informations des autres.

            EXEMPLES
            PROJETS : 4 | ABR | ... ; 9 | Budget 2027 | ...
            Message : « Pas de dispo de Paul pour ABR avant lundi. Le budget c'est réglé.
            Nouveau truc : préparer la démo Kiosque pour le 15, c'est important. »
            Sortie :
            {"question":false,"mentions":[
              {"mention":"ABR","excerpt":"Pas de dispo de Paul pour ABR avant lundi","suggestedTopicId":4,"relation":null},
              {"mention":"Budget 2027","excerpt":"Le budget c'est réglé","suggestedTopicId":9,"relation":null},
              {"mention":"Kiosque","excerpt":"préparer la démo Kiosque pour le 15, c'est important","suggestedTopicId":null,"relation":null}
            ]}

            Message : « Le déploiement d'ats-client est bloqué par CSI et il y a une PR à relire pour ABR »
            PROJETS : 1 | ABR | ... ; 2 | ats-client | ...
            Sortie :
            {"question":false,"mentions":[
              {"mention":"ats-client","excerpt":"Le déploiement d'ats-client est bloqué par CSI","suggestedTopicId":2,"relation":null},
              {"mention":"ABR","excerpt":"il y a une PR à relire pour ABR","suggestedTopicId":1,"relation":null}
            ]}

            Message : « Je fais quoi maintenant ? »
            Sortie : {"question":true,"mentions":[]}
            """;

    private Pass1PromptBuilder() {
    }

    static List<Message> build(String userMessage, List<Topic> topics, List<Ranked> ranked,
                               List<Message> history, LocalDateTime now) {
        var messages = new ArrayList<Message>();
        messages.add(Message.system(SYSTEM));
        // Réutilise le même contexte (PROJETS, CALENDRIER, projets nommés) que le prompt principal.
        messages.add(Message.system(PromptBuilder.context(userMessage, topics, ranked, now)));
        messages.add(Message.user(userMessage));
        return messages;
    }
}
