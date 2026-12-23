package com.sentinelapi.service;

import com.sentinelapi.model.Source;
import com.sentinelapi.model.dto.CreateSourceRequest;
import com.sentinelapi.model.dto.SourceResponse;
import com.sentinelapi.repository.SourceRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SourceService {

    private final SourceRepository sourceRepository;

    public SourceService(SourceRepository sourceRepository) {
        this.sourceRepository = sourceRepository;
    }

    @Transactional
    public SourceResponse createSource(CreateSourceRequest request) {
        String normalizedUrl = request.url().trim();
        if (sourceRepository.existsByUrl(normalizedUrl)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Source URL is already registered: " + normalizedUrl);
        }
        Source source = new Source(
                request.name().trim(),
                normalizedUrl,
                request.cssSelector() != null && !request.cssSelector().isBlank() ? request.cssSelector().trim() : null,
                request.checkIntervalMinutes(),
                request.filterCriteria() != null && !request.filterCriteria().isBlank() ? request.filterCriteria().trim() : null,
                request.maxAgeDays()
        );
        return SourceResponse.from(sourceRepository.save(source));
    }

    @Transactional(readOnly = true)
    public List<SourceResponse> listSources() {
        return sourceRepository.findAll().stream()
                .map(SourceResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public Source getEntityOrThrow(UUID id) {
        return sourceRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Source not found: " + id));
    }
}
