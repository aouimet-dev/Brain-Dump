package com.agenda.topic;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;

public interface TopicRepository extends JpaRepository<Topic, Long> {

    List<Topic> findByStateNotOrderByUpdatedAtDesc(TopicState state);

    List<Topic> findByStateInAndWakeUpAtLessThanEqual(List<TopicState> states, LocalDateTime now);
}
