package io.github.mohdabuzaransari9.tomato_live_backend.controllers;

import io.github.mohdabuzaransari9.tomato_live_backend.dto.EvalActorsRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.EvalActorsResponse;
import io.github.mohdabuzaransari9.tomato_live_backend.exceptions.ResourceNotFoundException;
import io.github.mohdabuzaransari9.tomato_live_backend.services.EvalService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/eval")
public class EvalController {

    private final EvalService evalService;
    private final boolean enabled;

    public EvalController(EvalService evalService, @Value("${eval.enabled:false}") boolean enabled) {
        this.evalService = evalService;
        this.enabled = enabled;
    }

    @PostMapping("/actors")
    public ResponseEntity<EvalActorsResponse> createActors(@RequestBody EvalActorsRequest request) {
        if (!enabled) {
            throw new ResourceNotFoundException("Eval endpoints are disabled");
        }
        return ResponseEntity.ok(evalService.createActors(request));
    }
}
