package com.agenda.repository;

import com.agenda.model.AdvisoryState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AdvisoryStateRepository extends JpaRepository<AdvisoryState, Long> {

    Optional<AdvisoryState> findTopByOrderByComputedAtDesc();
}
