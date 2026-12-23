package com.sentinelapi.model.dto;

import java.util.List;

public record AskResponse(
        String question,
        String answer,
        List<RetrievedAlertHit> sources
) {
}
