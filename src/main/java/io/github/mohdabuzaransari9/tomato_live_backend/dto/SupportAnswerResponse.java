package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import java.util.List;
import java.util.Map;

public record SupportAnswerResponse(
        boolean found,
        String answer,
        Long orderId,
        Long order_id,
        String status,
        String paymentStatus,
        String payment_status,
        Map<String, Object> riderLocation,
        Map<String, Object> rider_location,
        Integer etaMinutes,
        Integer eta_minutes,
        String delayReason,
        String delay_reason,
        boolean delayed,
        List<String> toolCalls
) {
}
