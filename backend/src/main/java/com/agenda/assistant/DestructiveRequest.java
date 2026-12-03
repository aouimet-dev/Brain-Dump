package com.agenda.assistant;

/**
 * Demande de suppression ou de fusion comprise par l'agent. Elle n'est JAMAIS appliquée directement :
 * elle est stockée dans l'état en attente du message de confirmation ({@link Clarification}) et
 * n'est exécutée que si l'utilisateur confirme.
 *
 * @param topicId     projet visé (source de la fusion)
 * @param targetId    projet cible d'une fusion s'il est reconnu en base, sinon null
 * @param targetTitle nom de la cible tel que résolu (ou tel que dit si inconnu) ; null pour DELETE
 * @param excerpt     la partie du message qui motive la demande
 */
public record DestructiveRequest(Kind kind, Long topicId, String title, Long targetId, String targetTitle, String excerpt) {

    public enum Kind { DELETE, MERGE_INTO }
}
