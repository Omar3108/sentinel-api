package com.sentinelapi.repository;

import com.sentinelapi.model.Snapshot;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SnapshotRepository extends JpaRepository<Snapshot, UUID> {

    Optional<Snapshot> findFirstBySourceIdOrderByCreatedAtDesc(UUID sourceId);
}
