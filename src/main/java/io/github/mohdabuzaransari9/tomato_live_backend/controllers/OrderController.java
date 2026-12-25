package io.github.mohdabuzaransari9.tomato_live_backend.controllers;

import io.github.mohdabuzaransari9.tomato_live_backend.dto.CreateOrderRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.OrderCreationResult;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.OrderResponse;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.StatusUpdateRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.services.OrderService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(
            @AuthenticationPrincipal User principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody @Valid CreateOrderRequest request) {
        OrderCreationResult result = orderService.createOrder(principal, request, idempotencyKey);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(OrderResponse.from(result.order()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrderResponse> getOrder(@PathVariable Long id,
                                                  @AuthenticationPrincipal User principal) {
        return ResponseEntity.ok(OrderResponse.from(orderService.getOrder(id, principal)));
    }

    @PostMapping("/{id}/status")
    public ResponseEntity<OrderResponse> updateStatus(@PathVariable Long id,
                                                      @RequestBody @Valid StatusUpdateRequest request,
                                                      @AuthenticationPrincipal User principal) {
        return ResponseEntity.ok(OrderResponse.from(orderService.updateStatus(id, request.getStatus(), principal)));
    }
}
