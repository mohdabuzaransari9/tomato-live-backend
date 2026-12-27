package io.github.mohdabuzaransari9.tomato_live_backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.CreateOrderRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.OrderCreationResult;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.OrderItemRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OrderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RestaurantRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.UserRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.services.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@AutoConfigureMockMvc
class OrderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RestaurantRepository restaurantRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderService orderService;

    private record AuthInfo(Long userId, String token) {
    }

    private AuthInfo signupAndLogin(String name, String role) throws Exception {
        String email = "test-" + UUID.randomUUID() + "@example.com";
        String signupBody = """
                {"name":"%s","email":"%s","password":"secret123","role":"%s"}
                """.formatted(name, email, role);
        MvcResult signupResult = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupBody))
                .andExpect(MockMvcResultMatchers.status().isCreated())
                .andReturn();
        Long userId = objectMapper.readTree(signupResult.getResponse().getContentAsString()).get("id").asLong();

        String loginBody = """
                {"email":"%s","password":"secret123"}
                """.formatted(email);
        MvcResult loginResult = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        String token = objectMapper.readTree(loginResult.getResponse().getContentAsString())
                .get("accessToken").asText();
        return new AuthInfo(userId, token);
    }

    private String orderBody(Long restaurantProfileId) {
        return """
                {"restaurant_id":%d,"items":[{"name":"Burger","quantity":2,"price":100},{"name":"Fries","quantity":1,"price":50}],"delivery_lat":28.61,"delivery_lng":77.20}
                """.formatted(restaurantProfileId);
    }

    private Long restaurantProfileId(AuthInfo restaurant) {
        User user = userRepository.findById(restaurant.userId()).orElseThrow();
        return restaurantRepository.findByUser(user).orElseThrow().getId();
    }

    private JsonNode createOrder(AuthInfo customer, Long restaurantProfileId, String idempotencyKey) throws Exception {
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post("/api/orders")
                        .header("Authorization", "Bearer " + customer.token())
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody(restaurantProfileId)))
                .andExpect(MockMvcResultMatchers.status().isCreated())
                .andExpect(MockMvcResultMatchers.jsonPath("$.status").value("PLACED"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.paymentStatus").value("PENDING"))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    @Test
    void createOrderIsIdempotentAndComputesTotal() throws Exception {
        AuthInfo customer = signupAndLogin("Customer", "CUSTOMER");
        AuthInfo restaurant = signupAndLogin("Restaurant", "RESTAURANT");
        Long restaurantProfileId = restaurantProfileId(restaurant);
        String key = "key-" + UUID.randomUUID();

        JsonNode first = createOrder(customer, restaurantProfileId, key);
        assertEquals(0, new BigDecimal("250").compareTo(first.get("total").decimalValue()));

        MvcResult second = mockMvc.perform(MockMvcRequestBuilders.post("/api/orders")
                        .header("Authorization", "Bearer " + customer.token())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody(restaurantProfileId)))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        JsonNode secondBody = objectMapper.readTree(second.getResponse().getContentAsString());
        assertEquals(first.get("id").asLong(), secondBody.get("id").asLong());
    }

    @Test
    void restaurantAcceptBeforePaymentIsRejected() throws Exception {
        AuthInfo customer = signupAndLogin("Customer", "CUSTOMER");
        AuthInfo restaurant = signupAndLogin("Restaurant", "RESTAURANT");
        Long restaurantProfileId = restaurantProfileId(restaurant);
        JsonNode order = createOrder(customer, restaurantProfileId, "key-" + UUID.randomUUID());

        mockMvc.perform(MockMvcRequestBuilders.post("/api/orders/" + order.get("id").asLong() + "/status")
                        .header("Authorization", "Bearer " + restaurant.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(MockMvcResultMatchers.status().isConflict())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    void illegalTransitionIsRejected() throws Exception {
        AuthInfo customer = signupAndLogin("Customer", "CUSTOMER");
        AuthInfo restaurant = signupAndLogin("Restaurant", "RESTAURANT");
        Long restaurantProfileId = restaurantProfileId(restaurant);
        JsonNode order = createOrder(customer, restaurantProfileId, "key-" + UUID.randomUUID());

        mockMvc.perform(MockMvcRequestBuilders.post("/api/orders/" + order.get("id").asLong() + "/status")
                        .header("Authorization", "Bearer " + customer.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELIVERED\"}"))
                .andExpect(MockMvcResultMatchers.status().isConflict());
    }

    @Test
    void malformedJsonReturns400() throws Exception {
        AuthInfo customer = signupAndLogin("Customer", "CUSTOMER");
        mockMvc.perform(MockMvcRequestBuilders.post("/api/orders")
                        .header("Authorization", "Bearer " + customer.token())
                        .header("Idempotency-Key", "bad-json-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"restaurant_id\": "))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void getOrderWithoutTokenReturns401() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/1"))
                .andExpect(MockMvcResultMatchers.status().isUnauthorized())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void nonNumericOrderIdReturns400() throws Exception {
        AuthInfo customer = signupAndLogin("Customer", "CUSTOMER");
        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/abc")
                        .header("Authorization", "Bearer " + customer.token()))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void invalidOrderPayloadsReturn400() throws Exception {
        AuthInfo customer = signupAndLogin("Customer", "CUSTOMER");
        AuthInfo restaurant = signupAndLogin("Restaurant", "RESTAURANT");
        Long restaurantProfileId = restaurantProfileId(restaurant);

        String emptyItems = """
                {"restaurant_id":%d,"items":[],"delivery_lat":28.61,"delivery_lng":77.20}
                """.formatted(restaurantProfileId);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/orders")
                        .header("Authorization", "Bearer " + customer.token())
                        .header("Idempotency-Key", "empty-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(emptyItems))
                .andExpect(MockMvcResultMatchers.status().isBadRequest());

        String zeroQuantity = """
                {"restaurant_id":%d,"items":[{"name":"Burger","quantity":0,"price":100}],"delivery_lat":28.61,"delivery_lng":77.20}
                """.formatted(restaurantProfileId);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/orders")
                        .header("Authorization", "Bearer " + customer.token())
                        .header("Idempotency-Key", "qty-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(zeroQuantity))
                .andExpect(MockMvcResultMatchers.status().isBadRequest());

        String negativePrice = """
                {"restaurant_id":%d,"items":[{"name":"Burger","quantity":1,"price":-50}],"delivery_lat":28.61,"delivery_lng":77.20}
                """.formatted(restaurantProfileId);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/orders")
                        .header("Authorization", "Bearer " + customer.token())
                        .header("Idempotency-Key", "price-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(negativePrice))
                .andExpect(MockMvcResultMatchers.status().isBadRequest());

        String missingLocation = """
                {"restaurant_id":%d,"items":[{"name":"Burger","quantity":1,"price":100}]}
                """.formatted(restaurantProfileId);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/orders")
                        .header("Authorization", "Bearer " + customer.token())
                        .header("Idempotency-Key", "loc-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(missingLocation))
                .andExpect(MockMvcResultMatchers.status().isBadRequest());
    }

    @Test
    void unassignedRiderCannotViewOrder() throws Exception {
        AuthInfo customer = signupAndLogin("Customer", "CUSTOMER");
        AuthInfo restaurant = signupAndLogin("Restaurant", "RESTAURANT");
        AuthInfo rider = signupAndLogin("Rider", "RIDER");
        Long restaurantProfileId = restaurantProfileId(restaurant);
        JsonNode order = createOrder(customer, restaurantProfileId, "key-" + UUID.randomUUID());

        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/" + order.get("id").asLong())
                        .header("Authorization", "Bearer " + rider.token()))
                .andExpect(MockMvcResultMatchers.status().isForbidden());
    }

    @Test
    void concurrentCreateWithSameIdempotencyKeyCreatesOneOrder() throws Exception {
        AuthInfo customer = signupAndLogin("Customer", "CUSTOMER");
        AuthInfo restaurant = signupAndLogin("Restaurant", "RESTAURANT");
        Long restaurantProfileId = restaurantProfileId(restaurant);
        User principal = userRepository.findById(customer.userId()).orElseThrow();

        OrderItemRequest item = new OrderItemRequest();
        item.setName("Burger");
        item.setQuantity(1);
        item.setPrice(new BigDecimal("250"));
        CreateOrderRequest request = new CreateOrderRequest();
        request.setRestaurantId(restaurantProfileId);
        request.setItems(List.of(item));
        request.setDeliveryLat(28.61);
        request.setDeliveryLng(77.20);
        String key = "race-" + UUID.randomUUID();

        int threads = 6;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        Set<Long> orderIds = ConcurrentHashMap.newKeySet();
        AtomicInteger errors = new AtomicInteger();
        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                try {
                    start.await();
                    OrderCreationResult result = orderService.createOrder(principal, request, key);
                    orderIds.add(result.order().getId());
                } catch (Exception ex) {
                    errors.incrementAndGet();
                }
            });
        }
        start.countDown();
        executor.shutdown();
        assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));

        assertEquals(0, errors.get());
        assertEquals(1, orderIds.size());
        long stored = orderRepository.findAll().stream()
                .filter(order -> key.equals(order.getIdempotencyKey()))
                .count();
        assertEquals(1, stored);
    }

    @Test
    void otherCustomerCannotViewOrder() throws Exception {
        AuthInfo customer = signupAndLogin("Customer", "CUSTOMER");
        AuthInfo otherCustomer = signupAndLogin("Other", "CUSTOMER");
        AuthInfo restaurant = signupAndLogin("Restaurant", "RESTAURANT");
        Long restaurantProfileId = restaurantProfileId(restaurant);
        JsonNode order = createOrder(customer, restaurantProfileId, "key-" + UUID.randomUUID());

        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/" + order.get("id").asLong())
                        .header("Authorization", "Bearer " + otherCustomer.token()))
                .andExpect(MockMvcResultMatchers.status().isForbidden());
        assertTrue(true);
    }
}
