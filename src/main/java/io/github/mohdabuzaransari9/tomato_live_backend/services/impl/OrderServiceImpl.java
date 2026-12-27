package io.github.mohdabuzaransari9.tomato_live_backend.services.impl;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.CreateOrderRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.OrderCreationResult;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.OrderItemRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Customer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.OrderItem;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Payment;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Restaurant;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OrderStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.PaymentStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.Role;
import io.github.mohdabuzaransari9.tomato_live_backend.exceptions.ConflictException;
import io.github.mohdabuzaransari9.tomato_live_backend.exceptions.ResourceNotFoundException;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.CustomerRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OrderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.PaymentRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RestaurantRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RiderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.services.OfferService;
import io.github.mohdabuzaransari9.tomato_live_backend.services.OrderService;
import io.github.mohdabuzaransari9.tomato_live_backend.tracking.TrackingService;
import io.github.mohdabuzaransari9.tomato_live_backend.utils.GeometryUtil;
import lombok.RequiredArgsConstructor;
import org.locationtech.jts.geom.Point;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    private final OrderRepository orderRepository;
    private final CustomerRepository customerRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final PaymentRepository paymentRepository;
    private final TrackingService trackingService;
    private final OfferService offerService;
    private final PlatformTransactionManager transactionManager;

    @Override
    public OrderCreationResult createOrder(User principal, CreateOrderRequest request, String idempotencyKey) {
        Customer customer = resolveCustomer(principal, request.getCustomerId());
        String key = (idempotencyKey == null || idempotencyKey.isBlank())
                ? UUID.randomUUID().toString() : idempotencyKey;

        Optional<Order> existing = orderRepository.findByIdempotencyKeyAndCustomer(key, customer);
        if (existing.isPresent()) {
            return new OrderCreationResult(existing.get(), false);
        }

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            return tx.execute(status -> createNewOrder(principal, request, key));
        } catch (DataIntegrityViolationException ex) {
            return orderRepository.findByIdempotencyKeyAndCustomer(key, customer)
                    .map(order -> new OrderCreationResult(order, false))
                    .orElseThrow(() -> ex);
        }
    }

    private OrderCreationResult createNewOrder(User principal, CreateOrderRequest request, String key) {
        Customer customer = resolveCustomer(principal, request.getCustomerId());
        Optional<Order> existing = orderRepository.findByIdempotencyKeyAndCustomer(key, customer);
        if (existing.isPresent()) {
            return new OrderCreationResult(existing.get(), false);
        }

        Restaurant restaurant = resolveRestaurant(request.getRestaurantId());

        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("Order must contain at least one item");
        }
        if (request.getTotal() != null && request.getTotal().signum() < 0) {
            throw new IllegalArgumentException("Total cannot be negative");
        }

        List<OrderItem> items = new ArrayList<>();
        BigDecimal computedTotal = BigDecimal.ZERO;
        for (OrderItemRequest itemRequest : request.getItems()) {
            if (itemRequest.getQuantity() != null && itemRequest.getQuantity() <= 0) {
                throw new IllegalArgumentException("Quantity must be at least 1");
            }
            if (itemRequest.getPrice() != null && itemRequest.getPrice().signum() < 0) {
                throw new IllegalArgumentException("Price cannot be negative");
            }
            int quantity = itemRequest.getQuantity() == null ? 1 : itemRequest.getQuantity();
            BigDecimal price = itemRequest.getPrice() == null ? BigDecimal.ZERO : itemRequest.getPrice();
            String name = itemRequest.getName() == null || itemRequest.getName().isBlank()
                    ? "Item" : itemRequest.getName();
            items.add(OrderItem.builder().name(name).quantity(quantity).price(price).build());
            computedTotal = computedTotal.add(price.multiply(BigDecimal.valueOf(quantity)));
        }
        BigDecimal total = computedTotal.signum() == 0 && request.getTotal() != null
                ? request.getTotal() : computedTotal;

        Point deliveryLocation = parseDeliveryLocation(request, restaurant.getLocation());
        if (deliveryLocation == null) {
            throw new IllegalArgumentException("Delivery location is required");
        }

        Order order = Order.builder()
                .customer(customer)
                .restaurant(restaurant)
                .status(OrderStatus.PLACED)
                .paymentStatus(PaymentStatus.PENDING)
                .deliveryLocation(deliveryLocation)
                .total(total)
                .idempotencyKey(key)
                .items(items)
                .build();
        items.forEach(item -> item.setOrder(order));
        Order savedOrder = orderRepository.save(order);

        paymentRepository.save(Payment.builder()
                .order(savedOrder)
                .amount(total)
                .status(PaymentStatus.PENDING)
                .build());

        return new OrderCreationResult(savedOrder, true);
    }

    @Override
    @Transactional(readOnly = true)
    public Order getOrder(Long orderId, User principal) {
        Order order = orderRepository.findWithAssignedRiderById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));
        if (hasRole(principal, Role.ADMIN)) {
            return order;
        }
        if (hasRole(principal, Role.CUSTOMER) && !order.getCustomer().getUser().getId().equals(principal.getId())) {
            throw new AccessDeniedException("Customer can only view own orders");
        }
        if (hasRole(principal, Role.RESTAURANT) && !order.getRestaurant().getUser().getId().equals(principal.getId())) {
            throw new AccessDeniedException("Restaurant can only view own orders");
        }
        if (hasRole(principal, Role.RIDER)) {
            Rider rider = riderRepository.findByUser(principal).orElse(null);
            if (rider == null || order.getAssignedRider() == null
                    || !order.getAssignedRider().getId().equals(rider.getId())) {
                throw new AccessDeniedException("Rider can only view orders assigned to them");
            }
        }
        return order;
    }

    @Override
    @Transactional
    public Order updateStatus(Long orderId, String targetStatusRaw, User principal) {
        OrderStatus target = parseStatus(targetStatusRaw);
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));

        switch (order.getStatus()) {
            case PLACED -> {
                if (target == OrderStatus.ACCEPTED) {
                    requireRestaurantOwner(order, principal);
                    if (order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
                        throw new ConflictException("Order cannot be accepted before payment succeeds");
                    }
                } else if (target == OrderStatus.CANCELLED) {
                    requireCustomerOrRestaurantOwner(order, principal);
                } else {
                    throw illegalTransition(order, target);
                }
            }
            case ACCEPTED -> {
                if (target == OrderStatus.READY) {
                    requireRestaurantOwner(order, principal);
                } else if (target == OrderStatus.CANCELLED) {
                    requireCustomerOrRestaurantOwner(order, principal);
                } else {
                    throw illegalTransition(order, target);
                }
            }
            case READY -> {
                if (target == OrderStatus.PICKED_UP) {
                    requireAssignedRider(order, principal);
                } else if (target == OrderStatus.CANCELLED) {
                    if (!hasRole(principal, Role.ADMIN)) {
                        throw new AccessDeniedException("Only admin can cancel a READY order");
                    }
                } else {
                    throw illegalTransition(order, target);
                }
            }
            case PICKED_UP -> {
                if (target == OrderStatus.DELIVERED) {
                    requireAssignedRider(order, principal);
                } else {
                    throw illegalTransition(order, target);
                }
            }
            default -> throw illegalTransition(order, target);
        }

        order.setStatus(target);
        if (target != OrderStatus.READY) {
            offerService.cancelPendingOffers(order);
        }
        trackingService.publishAfterCommit(order);
        return order;
    }

    private OrderStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Status is required");
        }
        String normalized = raw.trim().toUpperCase().replace("-", "_");
        return switch (normalized) {
            case "PICKEDUP", "IN_TRANSIT", "ON_THE_WAY" -> OrderStatus.PICKED_UP;
            case "CANCELED" -> OrderStatus.CANCELLED;
            default -> {
                try {
                    yield OrderStatus.valueOf(normalized);
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException("Unknown status: " + raw);
                }
            }
        };
    }

    private ConflictException illegalTransition(Order order, OrderStatus target) {
        return new ConflictException("Illegal transition from " + order.getStatus() + " to " + target);
    }

    private Customer resolveCustomer(User principal, Long requestedCustomerId) {
        if (hasRole(principal, Role.ADMIN) && requestedCustomerId != null) {
            return customerRepository.findById(requestedCustomerId)
                    .orElseThrow(() -> new ResourceNotFoundException("Customer not found with id: " + requestedCustomerId));
        }
        return customerRepository.findByUser(principal)
                .orElseThrow(() -> new AccessDeniedException("Only customers can create orders"));
    }

    private Restaurant resolveRestaurant(Long restaurantId) {
        return restaurantRepository.findById(restaurantId)
                .or(() -> restaurantRepository.findByUserId(restaurantId))
                .orElseThrow(() -> new ResourceNotFoundException("Restaurant not found with id: " + restaurantId));
    }

    private void requireCustomerOrRestaurantOwner(Order order, User principal) {
        if (hasRole(principal, Role.ADMIN)) {
            return;
        }
        if (hasRole(principal, Role.CUSTOMER)) {
            requireCustomerOwner(order, principal);
            return;
        }
        if (hasRole(principal, Role.RESTAURANT)) {
            requireRestaurantOwner(order, principal);
            return;
        }
        throw new AccessDeniedException("Not allowed to cancel this order");
    }

    private void requireCustomerOwner(Order order, User principal) {
        if (!hasRole(principal, Role.ADMIN)
                && !order.getCustomer().getUser().getId().equals(principal.getId())) {
            throw new AccessDeniedException("Customer can only act on own orders");
        }
    }

    private void requireRestaurantOwner(Order order, User principal) {
        if (!hasRole(principal, Role.ADMIN)
                && !order.getRestaurant().getUser().getId().equals(principal.getId())) {
            throw new AccessDeniedException("Restaurant can only act on own orders");
        }
    }

    private void requireAssignedRider(Order order, User principal) {
        if (hasRole(principal, Role.ADMIN)) {
            return;
        }
        Rider rider = riderRepository.findByUser(principal)
                .orElseThrow(() -> new AccessDeniedException("Only riders can perform this action"));
        if (order.getAssignedRider() == null || !order.getAssignedRider().getId().equals(rider.getId())) {
            throw new AccessDeniedException("Only the assigned rider can perform this action");
        }
    }

    private boolean hasRole(User principal, Role role) {
        return principal.getRoles() != null && principal.getRoles().contains(role);
    }

    private Point parseDeliveryLocation(CreateOrderRequest request, Point fallback) {
        Point fromNode = parsePointNode(request.getDeliveryLocation());
        if (fromNode != null) {
            return fromNode;
        }
        Point fromCustomerNode = parsePointNode(request.getCustomerLocation());
        if (fromCustomerNode != null) {
            return fromCustomerNode;
        }
        if (request.getDeliveryLat() != null && request.getDeliveryLng() != null) {
            return GeometryUtil.createPoint(request.getDeliveryLat(), request.getDeliveryLng());
        }
        if (request.getLat() != null && request.getLng() != null) {
            return GeometryUtil.createPoint(request.getLat(), request.getLng());
        }
        return fallback;
    }

    private Point parsePointNode(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isArray() && node.size() == 2) {
            return GeometryUtil.createPoint(node.get(1).asDouble(), node.get(0).asDouble());
        }
        if (node.isObject()) {
            JsonNode coordinates = node.get("coordinates");
            if (coordinates != null && coordinates.isArray() && coordinates.size() == 2) {
                return GeometryUtil.createPoint(coordinates.get(1).asDouble(), coordinates.get(0).asDouble());
            }
            Double lat = firstDouble(node, "lat", "latitude", "y");
            Double lng = firstDouble(node, "lng", "lon", "longitude", "x");
            if (lat != null && lng != null) {
                return GeometryUtil.createPoint(lat, lng);
            }
        }
        return null;
    }

    private Double firstDouble(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value != null && value.isNumber()) {
                return value.asDouble();
            }
        }
        return null;
    }
}
