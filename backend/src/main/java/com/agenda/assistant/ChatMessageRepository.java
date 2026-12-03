package com.agenda.assistant;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    List<ChatMessage> findByOrderByIdDesc(Limit limit);

    Optional<ChatMessage> findFirstByRoleOrderByIdDesc(ChatMessage.Role role);
}
