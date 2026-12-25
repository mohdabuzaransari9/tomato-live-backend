package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;

public record OrderCreationResult(
        Order order,
        boolean created
) {
}
