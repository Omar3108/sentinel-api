package com.sentinelapi.controller;

import com.sentinelapi.ai.RagAskService;
import com.sentinelapi.model.dto.AskRequest;
import com.sentinelapi.model.dto.AskResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ask")
public class AskController {

    private final RagAskService ragAskService;

    public AskController(RagAskService ragAskService) {
        this.ragAskService = ragAskService;
    }

    @PostMapping
    public AskResponse ask(@Valid @RequestBody AskRequest request) {
        return ragAskService.ask(request);
    }
}
