package com.agenda.assistant;

import com.agenda.assistant.Extraction.Mention;
import com.agenda.llm.LlmGateway.Message;
import com.agenda.topic.Topic;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Construit la conversation de la passe 2 : que change-t-on pour UN projet ? Le modèle ne voit que la fiche de ce
 * projet (ou « nouveau projet »), son extrait et le calendrier : aucun autre projet, aucune conversation.
 */
final class Pass2PromptBuilder {

    static final String SYSTEM = """
            Tu mets à jour l'état d'UN SEUL projet à partir d'un extrait du message de l'utilisateur.
            Tu reçois la FICHE du projet (son état actuel) et l'EXTRAIT. Tu ne connais aucun autre projet.

            Sortie : un objet JSON avec "kind", "mergeTarget", les champs modifiables, "addAliases", "removeAliases".

            kind :
            - UPDATE (par défaut) : nouvelle info, correction, blocage, échéance, prochaine étape.
            - COMPLETE : le PROJET ENTIER est fini. Une étape finie = UPDATE avec nextStep.
            - POSTPONE : l'utilisateur veut le reporter (mets wakeUpDate en SET).
            - REOPEN : le projet est TERMINÉ (voir FICHE) et le travail reprend.
            - RENAME : il demande de changer le NOM du projet (title en SET).
            - DELETE : il demande explicitement de SUPPRIMER le projet.
            - MERGE_INTO : il dit que ce projet est absorbé par un autre ; mergeTarget = le nom de l'autre projet.
            mergeTarget : null sauf pour MERGE_INTO.

            Champs modifiables : title, summary, nextStep, state, waitingOn, wakeUpDate, dueDate, priority, effort.
            Chacun est {"mode": ..., "value": ...} avec trois modes :
            - UNCHANGED : tu ne touches pas à ce champ (value null). C'est le mode par défaut.
            - SET : tu remplaces la valeur (value = la nouvelle valeur).
            - CLEAR : tu EFFACES la valeur (value null). Ex. « plus d'échéance », « je n'attends plus Paul ».
            Ne mets SET ou CLEAR que si l'extrait le demande ou l'implique clairement ; sinon UNCHANGED.

            Valeurs permises :
            - state : ACTIONABLE (il peut avancer), WAITING_ON_OTHER (il attend quelqu'un : waitingOn = qui), SNOOZED, DONE.
              Attention : « Luc attend mon estimé » = c'est LUI qui doit livrer → ACTIONABLE.
            - wakeUpDate (quand reprendre) et dueDate (échéance) : AAAA-MM-JJ, recopiés du CALENDRIER.
              « avant vendredi » ou « d'ici vendredi » = la date de vendredi.
            - priority : HIGH (urgent ou important), NORMAL, LOW (« pas pressé »). CLEAR = NORMAL.
            - effort : QUICK_WIN (moins de 15 min) ou DEEP_WORK (plus de 30 min) si évident.
            - summary : où en est le projet en 1 ou 2 phrases ; si le périmètre change, RÉÉCRIS-le en entier.
            - nextStep : la prochaine action concrète, commençant par un verbe à l'infinitif.
            - title : le nouveau nom, court (son code ou son sujet), seulement pour un renommage.
            addAliases / removeAliases : listes d'autres noms par lesquels l'utilisateur désigne ce projet
            (« ats-client, aussi appelé ATS » → addAliases ["ATS"]) ; [] sinon.

            Règles strictes :
            - N'invente rien : aucun fait, nom, date ou personne absent de l'extrait ou de la FICHE.
            - Ne développe pas les sigles (ABR, KIT, PRP...) : reprends-les tels quels.
            - Une demande de suppression ou de fusion doit être EXPLICITE (« supprime », « fusionne », « fait partie de »).
            - Un projet NOUVEAU : mets seulement les champs que l'extrait donne.

            EXEMPLES (calendrier : aujourd'hui = 2026-01-07, vendredi = 2026-01-09, lundi = 2026-01-12).
            Seuls les champs qui changent sont listés ; tous les autres sont {"mode": "UNCHANGED", "value": null}.
            - « Pas de dispo de Paul avant lundi » → kind UPDATE, state SET WAITING_ON_OTHER, waitingOn SET "Paul",
              wakeUpDate SET "2026-01-12".
            - « Finalement il n'y a plus d'échéance » → kind UPDATE, dueDate CLEAR.
            - « Je n'attends plus Paul, je peux avancer » → kind UPDATE, waitingOn CLEAR, state SET ACTIONABLE.
            - « Ce n'est plus urgent » → kind UPDATE, priority SET NORMAL.
            - « Le périmètre a changé : on ne fait plus que l'API » → kind UPDATE, summary SET "Périmètre réduit à l'API.",
              nextStep SET "Définir les endpoints de l'API".
            - « Renomme ABR en ABR-v2 » → kind RENAME, title SET "ABR-v2".
            - « ats-client s'appelle aussi ATS » → kind UPDATE, addAliases ["ATS"].
            - « Le budget c'est réglé » → kind COMPLETE.
            - « J'ai fini les tests, reste la doc » → kind UPDATE, nextStep SET "Rédiger la doc" (pas COMPLETE).
            - « Supprime ABR » → kind DELETE.
            - « ABR fait maintenant partie de ats-client » → kind MERGE_INTO, mergeTarget "ats-client".
            """;

    private Pass2PromptBuilder() {
    }

    /** @param topic le projet résolu, ou null pour un nouveau projet */
    static List<Message> build(Mention mention, Topic topic, String fallbackExcerpt, LocalDateTime now) {
        var messages = new ArrayList<Message>();
        messages.add(Message.system(SYSTEM));
        messages.add(Message.system("CONTEXTE\n" + PromptBuilder.calendar(now) + "\n" + card(mention, topic)));
        messages.add(Message.user(mention.effectiveExcerpt(fallbackExcerpt)));
        return messages;
    }

    static String card(Mention mention, Topic topic) {
        var sb = new StringBuilder();
        if (topic == null) {
            sb.append("FICHE : NOUVEAU PROJET (rien en base)\n");
            sb.append("nom donné par l'utilisateur : ").append(orDash(mention.mention())).append('\n');
        } else {
            sb.append("FICHE DU PROJET\n");
            sb.append("id : ").append(topic.getId()).append('\n');
            sb.append("titre : ").append(topic.getTitle()).append('\n');
            sb.append("autres noms : ").append(topic.aliases().isEmpty() ? "-" : String.join(", ", topic.aliases())).append('\n');
            sb.append("état : ").append(topic.getState()).append('\n');
            sb.append("attend : ").append(orDash(topic.getWaitingOn())).append('\n');
            sb.append("retour prévu : ").append(topic.getWakeUpAt() == null ? "-" : topic.getWakeUpAt().toLocalDate()).append('\n');
            sb.append("échéance : ").append(topic.getDueOn() == null ? "-" : topic.getDueOn()).append('\n');
            sb.append("priorité : ").append(topic.getPriority()).append('\n');
            sb.append("effort : ").append(topic.getEffort()).append('\n');
            sb.append("résumé : ").append(orDash(topic.getCurrentSummary())).append('\n');
            sb.append("prochaine étape : ").append(orDash(topic.getNextStep())).append('\n');
        }
        if (mention.relation() != null && !mention.relation().isBlank()) {
            sb.append("relation détectée dans le message : ").append(mention.relation().strip()).append('\n');
        }
        return sb.toString();
    }

    private static String orDash(String s) {
        return s == null || s.isBlank() ? "-" : s.replace('\n', ' ');
    }
}
