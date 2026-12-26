package io.github.mohdabuzaransari9.tomato_live_backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RestaurantRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.UserRepository;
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
import java.util.UUID;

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
