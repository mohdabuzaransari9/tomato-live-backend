package io.github.mohdabuzaransari9.tomato_live_backend.services;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Payment;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.ProcessedEvent;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.PaymentStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.exceptions.ConflictException;
import io.github.mohdabuzaransari9.tomato_live_backend.exceptions.ResourceNotFoundException;
import io.github.mohdabuzaransari9.tomato_live_backend.exceptions.WebhookSignatureException;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OrderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.PaymentRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.ProcessedEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class PaymentService {

    private static final long TOLERANCE_SECONDS = 300;

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final ProcessedEventRepository processedEventRepository;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    @Value("${payment.webhook-secret}")
    private String webhookSecret;

    public record WebhookResult(boolean duplicate, boolean ignored) {
    }

    public WebhookResult handleWebhook(String rawBody, String signatureHeader) {
        verifySignature(rawBody, signatureHeader);

        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid webhook body");
        }
        String eventId = textOrNull(root.get("id"));
        String type = textOrNull(root.get("type"));
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("Missing event id");
        }

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            return tx.execute(status -> processEvent(eventId, type, root));
        } catch (RuntimeException ex) {
            if (isUniqueViolation(ex)) {
                return new WebhookResult(true, false);
            }
            throw ex;
        }
    }

    private WebhookResult processEvent(String eventId, String type, JsonNode root) {
        if (processedEventRepository.existsById(eventId)) {
            return new WebhookResult(true, false);
        }

        JsonNode data = root.get("data");
        if (data == null || data.get("order_id") == null || data.get("amount") == null) {
            throw new IllegalArgumentException("Missing data.order_id or data.amount");
        }
        Long orderId;
        BigDecimal amount;
        try {
            orderId = Long.valueOf(data.get("order_id").asText());
            amount = new BigDecimal(data.get("amount").asText());
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid order_id or amount");
        }

        if (!"payment.succeeded".equals(type)) {
            markEventProcessed(eventId, type);
            return new WebhookResult(false, true);
        }

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));
        if (order.getTotal() == null || order.getTotal().compareTo(amount) != 0) {
            throw new ConflictException("Webhook amount does not match order total");
        }

        if (order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
            order.setPaymentStatus(PaymentStatus.SUCCEEDED);
            Payment payment = paymentRepository.findByOrder(order).orElse(null);
            if (payment != null) {
                payment.setStatus(PaymentStatus.SUCCEEDED);
                payment.setProviderRef(eventId);
                paymentRepository.save(payment);
            }
        }
        markEventProcessed(eventId, type);
        return new WebhookResult(false, false);
    }

    private boolean isUniqueViolation(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof DataIntegrityViolationException
                    || t.getClass().getSimpleName().equals("ConstraintViolationException")) {
                return true;
            }
        }
        return false;
    }

    private void markEventProcessed(String eventId, String type) {
        entityManager.persist(ProcessedEvent.builder()
                .eventId(eventId)
                .type(type)
                .build());
        entityManager.flush();
    }

    private void verifySignature(String rawBody, String signatureHeader) {
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw new WebhookSignatureException("Missing webhook signature");
        }
        String timestamp = null;
        String signature = null;
        for (String part : signatureHeader.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length == 2 && kv[0].equals("t")) {
                timestamp = kv[1];
            } else if (kv.length == 2 && kv[0].equals("v1")) {
                signature = kv[1];
            }
        }
        if (timestamp == null || signature == null) {
            throw new WebhookSignatureException("Malformed webhook signature");
        }
        long ts;
        try {
            ts = Long.parseLong(timestamp);
        } catch (NumberFormatException ex) {
            throw new WebhookSignatureException("Malformed webhook timestamp");
        }
        long now = System.currentTimeMillis() / 1000;
        if (Math.abs(now - ts) > TOLERANCE_SECONDS) {
            throw new WebhookSignatureException("Stale webhook timestamp");
        }
        String expected;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] signed = mac.doFinal((timestamp + "." + rawBody).getBytes(StandardCharsets.UTF_8));
            expected = HexFormat.of().formatHex(signed);
        } catch (Exception ex) {
            throw new WebhookSignatureException("Invalid webhook signature");
        }
        boolean matches = MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                signature.toLowerCase().getBytes(StandardCharsets.UTF_8));
        if (!matches) {
            throw new WebhookSignatureException("Invalid webhook signature");
        }
    }

    private String textOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }

    public Map<String, Object> toResponse(WebhookResult result) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("received", true);
        if (result.ignored()) {
            response.put("ignored", true);
        } else {
            response.put("duplicate", result.duplicate());
        }
        return response;
    }
}
