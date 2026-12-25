package io.github.mohdabuzaransari9.tomato_live_backend.controllers;

import io.github.mohdabuzaransari9.tomato_live_backend.services.PaymentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;

    @PostMapping("/webhook")
    public ResponseEntity<Map<String, Object>> webhook(
            @RequestBody String rawBody,
            @RequestHeader(value = "X-Signature", required = false) String signatureHeader) {
        PaymentService.WebhookResult result = paymentService.handleWebhook(rawBody, signatureHeader);
        return ResponseEntity.ok(paymentService.toResponse(result));
    }
}
