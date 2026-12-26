package io.github.mohdabuzaransari9.tomato_live_backend;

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

import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;

@SpringBootTest
@AutoConfigureMockMvc
class SupportControllerTest {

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

    private AuthInfo signupAndLogin(String role) throws Exception {
        String email = "support-" + UUID.randomUUID() + "@example.com";
        String signupBody = """
                {"name":"Support User","email":"%s","password":"secret123","role":"%s"}
                """.formatted(email, role);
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

    private Long createOrder(AuthInfo customer, AuthInfo restaurant) throws Exception {
        User restaurantUser = userRepository.findById(restaurant.userId()).orElseThrow();
        Long restaurantProfileId = restaurantRepository.findByUser(restaurantUser).orElseThrow().getId();
        String body = """
                {"restaurant_id":%d,"items":[{"name":"Burger","quantity":1,"price":250}],"delivery_lat":28.61,"delivery_lng":77.20}
                """.formatted(restaurantProfileId);
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post("/api/orders")
                        .header("Authorization", "Bearer " + customer.token())
                        .header("Idempotency-Key", "support-key-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    }

    @Test
    void askWhereIsMyOrderReturnsGroundedStatus() throws Exception {
        AuthInfo customer = signupAndLogin("CUSTOMER");
        AuthInfo restaurant = signupAndLogin("RESTAURANT");
        Long orderId = createOrder(customer, restaurant);

        String body = """
                {"question":"Where is my order?","order_id":%d}
                """.formatted(orderId);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/support/ask")
                        .header("Authorization", "Bearer " + customer.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.found").value(true))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status").value("PLACED"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.payment_status").value("PENDING"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.answer").value(containsString("PLACED")))
                .andExpect(MockMvcResultMatchers.jsonPath("$.toolCalls").value(hasItem("getOrderStatus")));
    }

    @Test
    void askWhyLateBeforePaymentClassifiesPaymentPending() throws Exception {
        AuthInfo customer = signupAndLogin("CUSTOMER");
        AuthInfo restaurant = signupAndLogin("RESTAURANT");
        Long orderId = createOrder(customer, restaurant);

        String body = """
                {"question":"Why is it late?","order_id":%d}
                """.formatted(orderId);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/support/ask")
                        .header("Authorization", "Bearer " + customer.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.delay_reason").value("payment_pending"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.answer").value(containsString("Payment is still pending")));
    }

    @Test
    void askUnknownOrderDoesNotInventStatus() throws Exception {
        AuthInfo customer = signupAndLogin("CUSTOMER");
        String body = """
                {"question":"Where is my order?","order_id":999999999}
                """;
        mockMvc.perform(MockMvcRequestBuilders.post("/api/support/ask")
                        .header("Authorization", "Bearer " + customer.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.found").value(false))
                .andExpect(MockMvcResultMatchers.jsonPath("$.delay_reason").value("order_not_found"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.answer").value(containsString("could not find")));
    }

    @Test
    void askExtractsOrderIdFromQuestionText() throws Exception {
        AuthInfo customer = signupAndLogin("CUSTOMER");
        AuthInfo restaurant = signupAndLogin("RESTAURANT");
        Long orderId = createOrder(customer, restaurant);

        String body = """
                {"question":"Where is my order %d?"}
                """.formatted(orderId);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/support/ask")
                        .header("Authorization", "Bearer " + customer.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.found").value(true))
                .andExpect(MockMvcResultMatchers.jsonPath("$.order_id").value(orderId));
    }
}
