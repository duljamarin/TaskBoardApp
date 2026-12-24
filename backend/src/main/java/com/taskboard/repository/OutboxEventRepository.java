package com.taskboard.repository;

import com.taskboard.model.entity.OutboxEvent;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.QueryHint;

import java.time.OffsetDateTime;
import java.util.List;

@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * The oldest pending events, locked so that two application instances running the relay do not
     * publish the same event twice.
     *
     * <p>{@code SKIP LOCKED} rather than waiting: another instance already holds those rows and is
     * publishing them, so this sweep should move on to the rest.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("SELECT e FROM OutboxEvent e WHERE e.publishedAt IS NULL AND e.failedAt IS NULL "
            + "ORDER BY e.createdAt ASC")
    List<OutboxEvent> findPendingForUpdate(Pageable pageable);

    /**
     * Drop delivered events older than the given cutoff, so the table does not grow without bound.
     */
    @Modifying
    @Query("DELETE FROM OutboxEvent e WHERE e.publishedAt IS NOT NULL AND e.publishedAt < :cutoff")
    int deletePublishedBefore(@Param("cutoff") OffsetDateTime cutoff);

    long countByPublishedAtIsNull();

    /**
     * How many events the relay has given up on — worth alerting on, since nothing retries them.
     */
    long countByFailedAtIsNotNull();
}
