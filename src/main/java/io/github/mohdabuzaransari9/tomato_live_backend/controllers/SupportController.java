package io.github.mohdabuzaransari9.tomato_live_backend.controllers;

import io.github.mohdabuzaransari9.tomato_live_backend.dto.SupportAnswerResponse;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.SupportAskRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.services.SupportService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/support")
@RequiredArgsConstructor
public class SupportController {

    private final SupportService supportService;

    @PostMapping("/ask")
    public ResponseEntity<SupportAnswerResponse> ask(
            @RequestBody @Valid SupportAskRequest request,
            @AuthenticationPrincipal User principal) {
        return ResponseEntity.ok(supportService.ask(principal, request));
    }
}
