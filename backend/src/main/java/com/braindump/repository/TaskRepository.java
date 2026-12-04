package com.braindump.repository;

import com.braindump.model.Task;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

public interface TaskRepository extends JpaRepository<Task, Long> {

    List<Task> findByStatusNot(Task.Status status);

    List<Task> findByStatusOrderByCompletedAtDesc(Task.Status status, Limit limit);

    @Query("select distinct t.category from Task t where t.category is not null order by t.category")
    List<String> categories();

    /** Les attentes échues redeviennent à faire ({@code waitingOn} est gardé : « de retour d'attente de Paul »). */
    @Transactional
    @Modifying
    @Query("update Task t set t.status = com.braindump.model.Task.Status.TODO, t.wakeUpAt = null "
            + "where t.status = com.braindump.model.Task.Status.WAITING and t.wakeUpAt <= :now")
    int wakeDue(LocalDateTime now);
}
