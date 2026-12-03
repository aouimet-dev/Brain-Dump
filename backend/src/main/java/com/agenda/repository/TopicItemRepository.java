package com.agenda.repository;

import com.agenda.model.TopicItem;
import com.agenda.model.TopicState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface TopicItemRepository extends JpaRepository<TopicItem, Long> {

    List<TopicItem> findByState(TopicState state);

    List<TopicItem> findByStateNotOrderByUpdatedAtDesc(TopicState state);

    List<TopicItem> findByStateAndWakeUpAtLessThanEqual(TopicState state, LocalDateTime dateTime);

    Optional<TopicItem> findFirstByTitleIgnoreCase(String title);
}
