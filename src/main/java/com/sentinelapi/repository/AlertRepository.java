package com.sentinelapi.repository;

import com.sentinelapi.model.Alert;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AlertRepository extends JpaRepository<Alert, UUID> {

    @Query("""
            SELECT a FROM Alert a
            JOIN FETCH a.source s
            WHERE a.createdAt >= :since
            ORDER BY a.createdAt DESC
            """)
    List<Alert> findRecentWithSource(@Param("since") Instant since, Pageable pageable);

    @Query("""
            SELECT a FROM Alert a
            JOIN FETCH a.source s
            WHERE s.id = :sourceId
            ORDER BY a.createdAt DESC
            """)
    List<Alert> findBySourceIdWithSource(@Param("sourceId") UUID sourceId, Pageable pageable);
}
