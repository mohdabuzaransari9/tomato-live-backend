package io.github.mohdabuzaransari9.tomato_live_backend.services.impl;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OrderStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OrderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.services.DispatchService;
import io.github.mohdabuzaransari9.tomato_live_backend.services.OfferService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class DispatchServiceImpl implements DispatchService {

    private final OrderRepository orderRepository;
    private final OfferService offerService;

    @Override
    public void dispatchReadyOrders() {
        List<Order> readyOrders = orderRepository.findByStatusAndAssignedRiderIsNullOrderByCreatedAtAsc(OrderStatus.READY);
        for (Order order : readyOrders) {
            try {
                offerService.createOfferForOrder(order.getId());
            } catch (Exception ex) {
                log.warn("Dispatch failed for order {}: {}", order.getId(), ex.getMessage());
            }
        }
    }
}
