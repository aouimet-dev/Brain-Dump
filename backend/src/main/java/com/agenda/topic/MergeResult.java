package com.agenda.topic;

import java.util.List;

/** Résultat d'une fusion : la cible à jour, le nombre de notes déplacées et les alias ajoutés à la cible. */
public record MergeResult(TopicDto target, int notesMoved, List<String> aliasesAdded) { }
