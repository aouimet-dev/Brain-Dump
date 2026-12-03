package com.agenda.assistant;

/** Ce que l'agent a réellement modifié, montré à l'utilisateur sous sa réponse. */
public record Change(Long topicId, String title, Kind kind, String detail) {

    public enum Kind { CREATED, UPDATED, WAITING, POSTPONED, COMPLETED, REOPENED, RENAMED, CLEARED, ALIASED, MERGED, DELETED }
}
