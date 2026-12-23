package com.sentinelapi.repository;

import com.sentinelapi.model.Source;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SourceRepository extends JpaRepository<Source, UUID> {

    boolean existsByUrl(String url);

    List<Source> findByActiveTrueOrderByLastCheckedAtAsc();
}
