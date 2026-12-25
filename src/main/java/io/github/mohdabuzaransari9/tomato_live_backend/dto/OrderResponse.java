package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OrderStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record OrderResponse(
        Long id,
        OrderStatus status,
        PaymentStatus paymentStatus,
        BigDecimal total,
        Long customerId,
        Long restaurantId,
        Long assignedRiderId,
        Long riderId,
        Instant createdAt,
        Instant updatedAt
) {
    public static OrderResponse from(Order order) {
        Long assignedRiderId = order.getAssignedRider() == null ? null : order.getAssignedRider().getId();
        return new OrderResponse(
                order.getId(),
                order.getStatus(),
                order.getPaymentStatus(),
                order.getTotal(),
                order.getCustomer() == null ? null : order.getCustomer().getId(),
                order.getRestaurant() == null ? null : order.getRestaurant().getId(),
                assignedRiderId,
                assignedRiderId,
                order.getCreatedAt(),
                order.getUpdatedAt());
    }
}
