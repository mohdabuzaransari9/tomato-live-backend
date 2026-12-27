package io.github.mohdabuzaransari9.tomato_live_backend.services;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.SupportAnswerResponse;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.SupportAskRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Customer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OrderStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.PaymentStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.Role;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.CustomerRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OrderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RiderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.tracking.TrackingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class SupportService {

    private static final Pattern ORDER_ID_IN_TEXT = Pattern.compile("order\\s*(?:id)?\\s*[:#]?\\s*(\\d+)", Pattern.CASE_INSENSITIVE);

    private final OrderRepository orderRepository;
    private final CustomerRepository customerRepository;
    private final RiderRepository riderRepository;
    private final ObjectMapper objectMapper;

    @Value("${openai.api-key:}")
    private String openAiApiKey;

    @Value("${openai.model:gpt-4o-mini}")
    private String openAiModel;

    @Transactional(readOnly = true)
    public SupportAnswerResponse ask(User principal, SupportAskRequest request) {
        List<String> toolCalls = new ArrayList<>();
        Long orderId = resolveOrderId(request);
        toolCalls.add("resolveOrder");

        Optional<Order> order = resolveOrder(orderId, principal);
        if (orderId == null && order.isEmpty()) {
            return notFound(null, toolCalls,
                    "Please share your order id so I can check its live status.");
        }
        if (order.isEmpty()) {
            return notFound(orderId, toolCalls,
                    "I could not find order " + orderId + " for your account. Please check the order id.");
        }

        Order found = order.get();
        toolCalls.add("getOrderStatus");
        toolCalls.add("getRiderLocation");
        toolCalls.add("getEta");
        toolCalls.add("classifyDelay");

        Map<String, Object> riderLocation = riderLocationOf(found);
        Integer eta = etaOf(found);
        DelayInfo delay = classifyDelay(found);
        String answer = buildAnswer(found, riderLocation, eta, delay, request.getQuestion());
        answer = verbalizeWithLlm(request.getQuestion(), found, riderLocation, eta, delay, answer);

        return new SupportAnswerResponse(
                true,
                answer,
                found.getId(),
                found.getId(),
                found.getStatus() == null ? null : found.getStatus().name(),
                found.getPaymentStatus() == null ? null : found.getPaymentStatus().name(),
                found.getPaymentStatus() == null ? null : found.getPaymentStatus().name(),
                riderLocation,
                riderLocation,
                eta,
                eta,
                delay.reason(),
                delay.reason(),
                delay.delayed(),
                List.copyOf(toolCalls));
    }

    private SupportAnswerResponse notFound(Long orderId, List<String> toolCalls, String answer) {
        return new SupportAnswerResponse(
                false, answer, orderId, orderId, null, null, null,
                null, null, null, null, "order_not_found", "order_not_found",
                false, List.copyOf(toolCalls));
    }

    private Long resolveOrderId(SupportAskRequest request) {
        if (request.getOrderId() != null) {
            return request.getOrderId();
        }
        String question = request.getQuestion();
        if (question != null) {
            Matcher matcher = ORDER_ID_IN_TEXT.matcher(question);
            if (matcher.find()) {
                try {
                    return Long.valueOf(matcher.group(1));
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private Optional<Order> resolveOrder(Long orderId, User principal) {
        if (orderId != null) {
            return orderRepository.findById(orderId)
                    .filter(order -> canView(order, principal));
        }
        if (principal.getRoles() != null && principal.getRoles().contains(Role.CUSTOMER)) {
            Optional<Customer> customer = customerRepository.findByUser(principal);
            if (customer.isPresent()) {
                return orderRepository.findFirstByCustomerOrderByCreatedAtDesc(customer.get());
            }
        }
        if (principal.getRoles() != null && principal.getRoles().contains(Role.RIDER)) {
            Optional<Rider> rider = riderRepository.findByUser(principal);
            if (rider.isPresent()) {
                return orderRepository.findFirstByAssignedRiderOrderByUpdatedAtDesc(rider.get());
            }
        }
        return Optional.empty();
    }

    private boolean canView(Order order, User principal) {
        if (principal.getRoles() == null || principal.getRoles().contains(Role.ADMIN)) {
            return true;
        }
        if (principal.getRoles().contains(Role.CUSTOMER)) {
            return order.getCustomer() != null
                    && order.getCustomer().getUser() != null
                    && principal.getId().equals(order.getCustomer().getUser().getId());
        }
        if (principal.getRoles().contains(Role.RESTAURANT)) {
            return order.getRestaurant() != null
                    && order.getRestaurant().getUser() != null
                    && principal.getId().equals(order.getRestaurant().getUser().getId());
        }
        if (principal.getRoles().contains(Role.RIDER)) {
            return order.getAssignedRider() != null
                    && principal.getId().equals(order.getAssignedRider().getUser().getId());
        }
        return false;
    }

    private Map<String, Object> riderLocationOf(Order order) {
        Rider rider = order.getAssignedRider();
        if (rider == null || rider.getCurrentLocation() == null) {
            return null;
        }
        Map<String, Object> location = new LinkedHashMap<>();
        location.put("lat", rider.getCurrentLocation().getY());
        location.put("lng", rider.getCurrentLocation().getX());
        location.put("lastLocationAt", rider.getLastLocationAt() == null ? null : rider.getLastLocationAt().toString());
        return location;
    }

    private Integer etaOf(Order order) {
        Rider rider = order.getAssignedRider();
        if (rider == null || rider.getCurrentLocation() == null || order.getDeliveryLocation() == null) {
            return null;
        }
        return TrackingService.calculateEtaMinutes(rider.getCurrentLocation(), order.getDeliveryLocation());
    }

    private record DelayInfo(String reason, boolean delayed, String explanation) {
    }

    private DelayInfo classifyDelay(Order order) {
        Instant updatedAt = order.getUpdatedAt();
        long waitingMinutes = updatedAt == null ? 0 : Math.max(0, Duration.between(updatedAt, Instant.now()).toMinutes());
        OrderStatus status = order.getStatus();

        if (status == OrderStatus.DELIVERED) {
            return new DelayInfo("delivered", false, "This order has already been delivered.");
        }
        if (status == OrderStatus.CANCELLED) {
            return new DelayInfo("cancelled", false, "This order was cancelled.");
        }
        if (status == OrderStatus.PLACED && order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
            return new DelayInfo("payment_pending", waitingMinutes >= 5,
                    "Payment is still pending, so the restaurant cannot accept the order yet.");
        }
        if (status == OrderStatus.PLACED) {
            return new DelayInfo("awaiting_restaurant_acceptance", waitingMinutes >= 10,
                    "The restaurant has not accepted the order yet.");
        }
        if (status == OrderStatus.ACCEPTED) {
            return new DelayInfo("restaurant_preparing", waitingMinutes >= 20,
                    "The restaurant is preparing the food.");
        }
        if (status == OrderStatus.READY && order.getAssignedRider() == null) {
            return new DelayInfo("awaiting_rider_assignment", waitingMinutes >= 5,
                    "Food is ready and we are still assigning the nearest available rider.");
        }
        if (isRiderOffline(order)) {
            if (order.getAssignedRider().getLastLocationAt() == null) {
                return new DelayInfo("rider_offline", true,
                        "The rider has not reported a location yet, so live tracking may be delayed.");
            }
            long staleMinutes = Math.max(0,
                    Duration.between(order.getAssignedRider().getLastLocationAt(), Instant.now()).toMinutes());
            return new DelayInfo("rider_offline", true,
                    "The rider's last location update was about " + staleMinutes
                            + (staleMinutes == 1 ? " minute" : " minutes")
                            + " ago, so live tracking may be delayed.");
        }
        if (status == OrderStatus.READY) {
            return new DelayInfo("rider_en_route_to_restaurant", false,
                    "A rider has been assigned and is heading to the restaurant.");
        }
        if (status == OrderStatus.PICKED_UP) {
            return new DelayInfo("in_transit", waitingMinutes >= 45,
                    "The rider has picked up the order and is on the way.");
        }
        return new DelayInfo("in_progress", false, "The order is in progress.");
    }

    private boolean isRiderOffline(Order order) {
        Rider rider = order.getAssignedRider();
        if (rider == null || rider.getLastLocationAt() == null) {
            return rider != null;
        }
        return rider.getLastLocationAt().isBefore(Instant.now().minusSeconds(60));
    }

    private String buildAnswer(Order order, Map<String, Object> riderLocation, Integer eta, DelayInfo delay, String question) {
        boolean asksWhyLate = question != null && question.toLowerCase().contains("late");
        boolean terminal = order.getStatus() == OrderStatus.DELIVERED
                || order.getStatus() == OrderStatus.CANCELLED;
        StringBuilder answer = new StringBuilder();
        if (asksWhyLate) {
            answer.append(delay.explanation()).append(" ");
        }
        answer.append("Order ").append(order.getId())
                .append(" is currently ").append(order.getStatus())
                .append(" and payment is ").append(order.getPaymentStatus()).append(".");
        if (!terminal) {
            if (riderLocation != null) {
                answer.append(" Your rider's last known location is lat ")
                        .append(riderLocation.get("lat")).append(", lng ").append(riderLocation.get("lng")).append(".");
            }
            if (eta != null) {
                if ("rider_offline".equals(delay.reason())) {
                    answer.append(" Based on that last known location, estimated arrival is about ");
                } else {
                    answer.append(" Estimated arrival is about ");
                }
                answer.append(eta).append(eta == 1 ? " minute." : " minutes.");
            }
        }
        if (!asksWhyLate && delay.delayed()) {
            answer.append(" ").append(delay.explanation());
        }
        return answer.toString();
    }

    private String verbalizeWithLlm(String question, Order order, Map<String, Object> riderLocation,
                                    Integer eta, DelayInfo delay, String fallbackAnswer) {
        if (openAiApiKey == null || openAiApiKey.isBlank() || question == null || question.isBlank()) {
            return fallbackAnswer;
        }
        try {
            Map<String, Object> facts = new LinkedHashMap<>();
            facts.put("order_id", order.getId());
            facts.put("status", order.getStatus() == null ? null : order.getStatus().name());
            facts.put("payment_status", order.getPaymentStatus() == null ? null : order.getPaymentStatus().name());
            facts.put("total", order.getTotal());
            facts.put("rider_location", riderLocation);
            facts.put("eta_minutes", eta);
            facts.put("delay_reason", delay.reason());
            facts.put("delayed", delay.delayed());
            String factsJson = objectMapper.writeValueAsString(facts);

            Map<String, Object> requestBody = new LinkedHashMap<>();
            requestBody.put("model", openAiModel);
            requestBody.put("messages", List.of(
                    Map.of("role", "system", "content",
                            "Answer the customer question using ONLY these JSON facts. Never invent a status, location, ETA or time that is not in the facts. If a fact is null, say it is not available yet. Facts: " + factsJson),
                    Map.of("role", "user", "content", question)));
            requestBody.put("max_tokens", 200);

            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(3000);
            factory.setReadTimeout(7000);
            RestClient client = RestClient.builder()
                    .baseUrl("https://api.openai.com")
                    .requestFactory(factory)
                    .build();
            JsonNode response = client.post()
                    .uri("/v1/chat/completions")
                    .header("Authorization", "Bearer " + openAiApiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .body(JsonNode.class);
            if (response != null) {
                JsonNode content = response.path("choices").path(0).path("message").path("content");
                if (content.isTextual() && !content.asText().isBlank()) {
                    return content.asText().trim();
                }
            }
            return fallbackAnswer;
        } catch (Exception ex) {
            log.warn("LLM verbalization failed, using deterministic answer: {}", ex.getMessage());
            return fallbackAnswer;
        }
    }
}
