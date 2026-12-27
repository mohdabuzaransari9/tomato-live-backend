package io.github.mohdabuzaransari9.tomato_live_backend;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Customer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Restaurant;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OrderStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.PaymentStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.Role;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.CustomerRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OrderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RestaurantRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RiderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.UserRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.security.JwtService;
import io.github.mohdabuzaransari9.tomato_live_backend.tracking.TrackingService;
import io.github.mohdabuzaransari9.tomato_live_backend.utils.GeometryUtil;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Point;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@AutoConfigureMockMvc
class TrackingServiceTest {

    @Autowired
    private TrackingService trackingService;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private RestaurantRepository restaurantRepository;

    @Autowired
    private RiderRepository riderRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private JwtService jwtService;

    @Test
    void etaForKnownDistanceIsSensible() {
        Point from = GeometryUtil.createPoint(28.61, 77.20);
        Point to = GeometryUtil.createPoint(28.71, 77.30);
        Integer eta = TrackingService.calculateEtaMinutes(from, to);
        assertNotNull(eta);
        assertTrue(eta >= 30 && eta <= 42, "eta was " + eta);
    }

    @Test
    void etaForSamePointIsOneMinute() {
        Point point = GeometryUtil.createPoint(28.61, 77.20);
        assertEquals(1, TrackingService.calculateEtaMinutes(point, point));
    }

    @Test
    void subscribePublishAndPayloadWork() {
        Point riderPoint = GeometryUtil.createPoint(28.61, 77.20);
        Point deliveryPoint = GeometryUtil.createPoint(28.71, 77.30);

        User customerUser = saveUser(Role.CUSTOMER);
        Customer customer = customerRepository.save(Customer.builder().user(customerUser).build());
        User restaurantUser = saveUser(Role.RESTAURANT);
        Restaurant restaurant = restaurantRepository.save(Restaurant.builder()
                .user(restaurantUser).name("Test Restaurant").location(riderPoint).open(true).build());
        User riderUser = saveUser(Role.RIDER);
        Rider rider = riderRepository.save(Rider.builder()
                .user(riderUser).currentLocation(riderPoint).lastLocationAt(Instant.now())
                .capacity(2).available(true).build());
        Order order = orderRepository.save(Order.builder()
                .customer(customer)
                .restaurant(restaurant)
                .assignedRider(rider)
                .status(OrderStatus.PICKED_UP)
                .paymentStatus(PaymentStatus.SUCCEEDED)
                .deliveryLocation(deliveryPoint)
                .total(new BigDecimal("250"))
                .idempotencyKey("tracking-test-" + UUID.randomUUID())
                .build());

        SseEmitter emitter = trackingService.subscribe(order.getId());
        trackingService.sendInitial(order.getId(), emitter, order);
        trackingService.publish(order);

        Map<String, Object> payload = trackingService.buildPayload(order);
        assertEquals(order.getId(), payload.get("order_id"));
        assertEquals("PICKED_UP", payload.get("status"));
        assertNotNull(payload.get("rider_location"));
        assertNotNull(payload.get("eta_minutes"));

        // Reloaded (detached) order must still expose rider location for the SSE snapshot.
        Order reloaded = orderRepository.findWithAssignedRiderById(order.getId()).orElseThrow();
        Map<String, Object> reloadedPayload = trackingService.buildPayload(reloaded);
        assertNotNull(reloadedPayload.get("rider_location"));

        emitter.complete();
    }

    @Test
    void trackWithoutTokenReturns401() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/1/track"))
                .andExpect(MockMvcResultMatchers.status().isUnauthorized())
                .andExpect(unauthorizedCode());
    }

    private org.springframework.test.web.servlet.ResultMatcher unauthorizedCode() {
        return MockMvcResultMatchers.jsonPath("$.code").value("UNAUTHORIZED");
    }

    @Test
    void trackWithTokenQueryParamStartsAsync() throws Exception {
        User customerUser = saveUser(Role.CUSTOMER);
        Customer customer = customerRepository.save(Customer.builder().user(customerUser).build());
        User restaurantUser = saveUser(Role.RESTAURANT);
        Restaurant restaurant = restaurantRepository.save(Restaurant.builder()
                .user(restaurantUser).name("Test Restaurant").open(true).build());
        Order order = orderRepository.save(Order.builder()
                .customer(customer)
                .restaurant(restaurant)
                .status(OrderStatus.PLACED)
                .paymentStatus(PaymentStatus.PENDING)
                .total(new BigDecimal("250"))
                .idempotencyKey("tracking-query-test-" + UUID.randomUUID())
                .build());
        String token = jwtService.generateToken(customerUser);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/" + order.getId() + "/track")
                        .param("token", token))
                .andExpect(MockMvcResultMatchers.request().asyncStarted())
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.header().string("Content-Type", org.hamcrest.Matchers.containsString("text/event-stream")));
    }

    @Test
    void trackWithWrongOwnerQueryTokenReturns403() throws Exception {
        User owner = saveUser(Role.CUSTOMER);
        Customer customer = customerRepository.save(Customer.builder().user(owner).build());
        User other = saveUser(Role.CUSTOMER);
        customerRepository.save(Customer.builder().user(other).build());
        User restaurantUser = saveUser(Role.RESTAURANT);
        Restaurant restaurant = restaurantRepository.save(Restaurant.builder()
                .user(restaurantUser).name("Test Restaurant").open(true).build());
        Order order = orderRepository.save(Order.builder()
                .customer(customer)
                .restaurant(restaurant)
                .status(OrderStatus.PLACED)
                .paymentStatus(PaymentStatus.PENDING)
                .total(new BigDecimal("250"))
                .idempotencyKey("tracking-owner-test-" + UUID.randomUUID())
                .build());
        String otherToken = jwtService.generateToken(other);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/" + order.getId() + "/track")
                        .param("token", otherToken))
                .andExpect(MockMvcResultMatchers.status().isForbidden())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void trackOnceParamCompletesAfterInitialEvent() throws Exception {
        User customerUser = saveUser(Role.CUSTOMER);
        Customer customer = customerRepository.save(Customer.builder().user(customerUser).build());
        User restaurantUser = saveUser(Role.RESTAURANT);
        Restaurant restaurant = restaurantRepository.save(Restaurant.builder()
                .user(restaurantUser).name("Test Restaurant").open(true).build());
        Order order = orderRepository.save(Order.builder()
                .customer(customer)
                .restaurant(restaurant)
                .status(OrderStatus.PLACED)
                .paymentStatus(PaymentStatus.PENDING)
                .total(new BigDecimal("250"))
                .idempotencyKey("tracking-once-test-" + UUID.randomUUID())
                .build());
        String token = jwtService.generateToken(customerUser);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/" + order.getId() + "/track")
                        .param("token", token)
                        .param("once", "true")
                        .header("Accept", "text/event-stream"))
                .andExpect(MockMvcResultMatchers.request().asyncStarted())
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.header()
                        .string("Content-Type", org.hamcrest.Matchers.containsString("text/event-stream")));
    }

    @Test
    void trackUnknownOrderWithEventStreamAcceptReturns404() throws Exception {
        User customerUser = saveUser(Role.CUSTOMER);
        customerRepository.save(Customer.builder().user(customerUser).build());
        String token = jwtService.generateToken(customerUser);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/999999999/track")
                        .param("token", token)
                        .param("once", "true")
                        .header("Accept", "text/event-stream"))
                .andExpect(MockMvcResultMatchers.status().isNotFound())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void trackNegativeOrderIdWithEventStreamAcceptReturns404() throws Exception {
        User customerUser = saveUser(Role.CUSTOMER);
        customerRepository.save(Customer.builder().user(customerUser).build());
        String token = jwtService.generateToken(customerUser);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/-1/track")
                        .param("token", token)
                        .param("once", "true")
                        .header("Accept", "text/event-stream"))
                .andExpect(MockMvcResultMatchers.status().isNotFound())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void trackNonNumericOrderIdWithEventStreamAcceptReturns400() throws Exception {
        User customerUser = saveUser(Role.CUSTOMER);
        customerRepository.save(Customer.builder().user(customerUser).build());
        String token = jwtService.generateToken(customerUser);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/abc/track")
                        .param("token", token)
                        .param("once", "true")
                        .header("Accept", "text/event-stream"))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void trackWrongOwnerWithEventStreamAcceptReturns403() throws Exception {
        User owner = saveUser(Role.CUSTOMER);
        Customer customer = customerRepository.save(Customer.builder().user(owner).build());
        User other = saveUser(Role.CUSTOMER);
        customerRepository.save(Customer.builder().user(other).build());
        User restaurantUser = saveUser(Role.RESTAURANT);
        Restaurant restaurant = restaurantRepository.save(Restaurant.builder()
                .user(restaurantUser).name("Test Restaurant").open(true).build());
        Order order = orderRepository.save(Order.builder()
                .customer(customer)
                .restaurant(restaurant)
                .status(OrderStatus.PLACED)
                .paymentStatus(PaymentStatus.PENDING)
                .total(new BigDecimal("250"))
                .idempotencyKey("tracking-sse-owner-test-" + UUID.randomUUID())
                .build());
        String otherToken = jwtService.generateToken(other);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/" + order.getId() + "/track")
                        .param("token", otherToken)
                        .param("once", "true")
                        .header("Accept", "text/event-stream"))
                .andExpect(MockMvcResultMatchers.status().isForbidden())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("FORBIDDEN"));
    }

    private User saveUser(Role role) {
        return userRepository.save(User.builder()
                .name("Test " + role)
                .email("tracking-" + UUID.randomUUID() + "@example.com")
                .passwordHash("test")
                .roles(Set.of(role))
                .build());
    }
}
