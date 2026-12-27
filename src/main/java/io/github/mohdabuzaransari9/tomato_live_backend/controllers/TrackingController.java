package io.github.mohdabuzaransari9.tomato_live_backend.controllers;

import io.github.mohdabuzaransari9.tomato_live_backend.advices.ApiError;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.exceptions.ResourceNotFoundException;
import io.github.mohdabuzaransari9.tomato_live_backend.services.OrderService;
import io.github.mohdabuzaransari9.tomato_live_backend.tracking.TrackingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class TrackingController {

    private final OrderService orderService;
    private final TrackingService trackingService;

    @GetMapping("/{id}/track")
    public ResponseEntity<?> trackOrder(@PathVariable Long id,
                                        @RequestParam(defaultValue = "false") boolean once,
                                        @AuthenticationPrincipal User principal) {
        Order order;
        try {
            order = orderService.getOrder(id, principal);
        } catch (ResourceNotFoundException ex) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(ApiError.builder()
                            .status(HttpStatus.NOT_FOUND.value())
                            .code("NOT_FOUND")
                            .message(ex.getMessage())
                            .build());
        } catch (AccessDeniedException ex) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(ApiError.builder()
                            .status(HttpStatus.FORBIDDEN.value())
                            .code("FORBIDDEN")
                            .message("Access denied")
                            .build());
        }
        SseEmitter emitter = trackingService.subscribe(id);
        trackingService.sendInitial(id, emitter, order);
        if (once) {
            emitter.complete();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .body(emitter);
    }
}
