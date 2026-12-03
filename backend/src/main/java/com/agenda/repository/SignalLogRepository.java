package com.agenda.repository;

import com.agenda.model.SignalLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SignalLogRepository extends JpaRepository<SignalLog, Long> {

    List<SignalLog> findTop20ByOrderByCreatedAtDesc();

    List<SignalLog> findByTopicIdOrderByCreatedAtDesc(Long topicId);
}
