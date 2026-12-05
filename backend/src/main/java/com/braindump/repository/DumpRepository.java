package com.braindump.repository;

import com.braindump.model.Dump;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface DumpRepository extends JpaRepository<Dump, Long> {

    List<Dump> findByStatusOrderByIdAsc(Dump.Status status);

    List<Dump> findByOrderByIdDesc(Limit limit);

    long countByStatus(Dump.Status status);

    /** Au démarrage : un lot interrompu (app fermée pendant le triage) repasse en file. */
    @Transactional
    @Modifying
    @Query(
            "update Dump d set d.status = com.braindump.model.Dump.Status.PENDING where d.status = com.braindump.model.Dump.Status.PROCESSING")
    int requeueInterrupted();
}
