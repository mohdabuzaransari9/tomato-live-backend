package io.github.mohdabuzaransari9.tomato_live_backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RestaurantRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.services.PaymentService;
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

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@AutoConfigureMockMvc
class PaymentControllerTest {

    private static final String SECRET = "whsec_aiopen_r2_test";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RestaurantRepository restaurantRepository;

    @Autowired
    private PaymentService paymentService;

    private record AuthInfo(Long userId, String token) {
    }

    private record CreatedOrder(Long id, String customerToken, String restaurantToken) {
    }

    private AuthInfo signupAndLogin(String name, String role) throws Exception {
        String email = "pay-" + UUID.randomUUID() + "@example.com";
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

    private CreatedOrder createOrder() throws Exception {
        AuthInfo customer = signupAndLogin("Customer", "CUSTOMER");
        AuthInfo restaurant = signupAndLogin("Restaurant", "RESTAURANT");
        User restaurantUser = userRepository.findById(restaurant.userId()).orElseThrow();
        Long restaurantProfileId = restaurantRepository.findByUser(restaurantUser).orElseThrow().getId();

        String body = """
                {"restaurant_id":%d,"items":[{"name":"Burger","quantity":2,"price":100},{"name":"Fries","quantity":1,"price":50}],"delivery_lat":28.61,"delivery_lng":77.20}
                """.formatted(restaurantProfileId);
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post("/api/orders")
                        .header("Authorization", "Bearer " + customer.token())
                        .header("Idempotency-Key", "pay-key-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isCreated())
                .andReturn();
        Long orderId = objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
        return new CreatedOrder(orderId, customer.token(), restaurant.token());
    }

    private String sign(String secret, String timestamp, String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] signed = mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8));
        return "t=" + timestamp + ",v1=" + HexFormat.of().formatHex(signed);
    }

    private String webhookBody(String eventId, Long orderId, int amount) {
        return """
                {"id":"%s","type":"payment.succeeded","data":{"order_id":%d,"amount":%d}}
                """.formatted(eventId, orderId, amount).trim();
    }

    @Test
    void concurrentDuplicateWebhookProcessedOnce() throws Exception {
        CreatedOrder order = createOrder();
        String body = webhookBody("evt-race-" + UUID.randomUUID(), order.id(), 250);
        String timestamp = String.valueOf(System.currentTimeMillis() / 1000);
        String signature = sign(SECRET, timestamp, body);

        int threads = 6;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        ConcurrentLinkedQueue<PaymentService.WebhookResult> results = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<Exception> errors = new ConcurrentLinkedQueue<>();
        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                try {
                    start.await();
                    results.add(paymentService.handleWebhook(body, signature));
                } catch (Exception ex) {
                    errors.add(ex);
                }
            });
        }
        start.countDown();
        executor.shutdown();
        assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));

        assertEquals(0, errors.size());
        assertEquals(threads, results.size());
        long fresh = results.stream().filter(r -> !r.duplicate()).count();
        assertEquals(1, fresh);
    }

    @Test
    void validWebhookMarksPaidAndRestaurantCanAccept() throws Exception {
        CreatedOrder order = createOrder();
        String body = webhookBody("evt-" + UUID.randomUUID(), order.id(), 250);
        String timestamp = String.valueOf(System.currentTimeMillis() / 1000);
        String signature = sign(SECRET, timestamp, body);

        mockMvc.perform(MockMvcRequestBuilders.post("/api/payments/webhook")
                        .header("X-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.received").value(true))
                .andExpect(MockMvcResultMatchers.jsonPath("$.duplicate").value(false));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/" + order.id())
                        .header("Authorization", "Bearer " + order.customerToken()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.paymentStatus").value("SUCCEEDED"));

        mockMvc.perform(MockMvcRequestBuilders.post("/api/orders/" + order.id() + "/status")
                        .header("Authorization", "Bearer " + order.restaurantToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.status").value("ACCEPTED"));
    }

    @Test
    void forgedSignatureIsRejected() throws Exception {
        CreatedOrder order = createOrder();
        String body = webhookBody("evt-" + UUID.randomUUID(), order.id(), 250);
        String timestamp = String.valueOf(System.currentTimeMillis() / 1000);
        String signature = sign("wrong-secret", timestamp, body);

        mockMvc.perform(MockMvcRequestBuilders.post("/api/payments/webhook")
                        .header("X-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isUnauthorized())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("INVALID_SIGNATURE"));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/" + order.id())
                        .header("Authorization", "Bearer " + order.customerToken()))
                .andExpect(MockMvcResultMatchers.jsonPath("$.paymentStatus").value("PENDING"));
    }

    @Test
    void replayedWebhookIsIdempotent() throws Exception {
        CreatedOrder order = createOrder();
        String body = webhookBody("evt-" + UUID.randomUUID(), order.id(), 250);
        String timestamp = String.valueOf(System.currentTimeMillis() / 1000);
        String signature = sign(SECRET, timestamp, body);

        mockMvc.perform(MockMvcRequestBuilders.post("/api/payments/webhook")
                        .header("X-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.duplicate").value(false));

        mockMvc.perform(MockMvcRequestBuilders.post("/api/payments/webhook")
                        .header("X-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.duplicate").value(true));
    }

    @Test
    void amountMismatchIsRejected() throws Exception {
        CreatedOrder order = createOrder();
        String body = webhookBody("evt-" + UUID.randomUUID(), order.id(), 999);
        String timestamp = String.valueOf(System.currentTimeMillis() / 1000);
        String signature = sign(SECRET, timestamp, body);

        mockMvc.perform(MockMvcRequestBuilders.post("/api/payments/webhook")
                        .header("X-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isConflict())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("CONFLICT"));
    }
}
