package com.agenda.assistant;

import com.agenda.planning.DashboardDto;

import java.util.List;

/** Réponse à un message : les nouveaux messages de la conversation et le tableau de bord à jour. */
public record AssistantTurn(List<ChatMessageDto> messages, DashboardDto dashboard) {
}
