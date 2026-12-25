package io.github.mohdabuzaransari9.tomato_live_backend.services;

import io.github.mohdabuzaransari9.tomato_live_backend.dto.CreateOrderRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.OrderCreationResult;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;

public interface OrderService {

    OrderCreationResult createOrder(User principal, CreateOrderRequest request, String idempotencyKey);

    Order getOrder(Long orderId, User principal);

    Order updateStatus(Long orderId, String targetStatus, User principal);
}
