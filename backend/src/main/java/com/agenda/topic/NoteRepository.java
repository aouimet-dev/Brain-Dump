package com.agenda.topic;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface NoteRepository extends JpaRepository<Note, Long> {

    List<Note> findByTopicIdOrderByCreatedAtDesc(Long topicId);

    void deleteByTopicId(Long topicId);

    /** Rattache toutes les notes d'un projet à un autre ; retourne leur nombre. */
    @Modifying(flushAutomatically = true)
    @Query("update Note n set n.topicId = :target where n.topicId = :source")
    int moveNotes(@Param("source") Long source, @Param("target") Long target);
}
