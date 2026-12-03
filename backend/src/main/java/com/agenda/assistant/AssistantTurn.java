package com.agenda.assistant;

import com.agenda.planning.DashboardDto;

import java.util.List;

/**
 * Réponse à un message : les nouveaux messages de la conversation et le tableau de bord à jour. Une suppression /
 * fusion demandée arrive comme un message avec options Confirmer / Annuler, jamais déjà appliquée.
 */
public record AssistantTurn(List<ChatMessageDto> messages, DashboardDto dashboard) { }
