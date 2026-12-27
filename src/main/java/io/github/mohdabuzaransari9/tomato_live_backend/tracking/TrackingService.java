package io.github.mohdabuzaransari9.tomato_live_backend.tracking;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import lombok.extern.slf4j.Slf4j;
import org.locationtech.jts.geom.Point;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Slf4j
@Service
public class TrackingService {

    private static final long EMITTER_TIMEOUT_MS = 30L * 60 * 1000;
    private static final double EARTH_RADIUS_KM = 6371.0;
    private static final double SPEED_KMH = 25.0;

    private final Map<Long, CopyOnWriteArrayList<SseEmitter>> emittersByOrder = new ConcurrentHashMap<>();

    public SseEmitter subscribe(Long orderId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        emittersByOrder.computeIfAbsent(orderId, id -> new CopyOnWriteArrayList<>()).add(emitter);
        emitter.onCompletion(() -> remove(orderId, emitter));
        emitter.onTimeout(() -> {
            remove(orderId, emitter);
            emitter.complete();
        });
        emitter.onError(ex -> remove(orderId, emitter));
        return emitter;
    }

    public void sendInitial(Long orderId, SseEmitter emitter, Order order) {
        try {
            synchronized (emitter) {
                emitter.send(SseEmitter.event().name("update").data(buildPayload(order)));
            }
        } catch (Exception ex) {
            remove(orderId, emitter);
        }
    }

    public void publish(Order order) {
        if (order == null) {
            return;
        }
        List<SseEmitter> emitters = emittersByOrder.get(order.getId());
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        Map<String, Object> payload = buildPayload(order);
        for (SseEmitter emitter : new ArrayList<>(emitters)) {
            try {
                synchronized (emitter) {
                    emitter.send(SseEmitter.event().name("update").data(payload));
                }
            } catch (Exception ex) {
                log.warn("Failed to send tracking update for order {}, removing emitter", order.getId(), ex);
                remove(order.getId(), emitter);
            }
        }
    }

    public void publishAfterCommit(Order order) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish(order);
                }
            });
        } else {
            publish(order);
        }
    }

    public Map<String, Object> buildPayload(Order order) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("order_id", order.getId());
        payload.put("status", order.getStatus() == null ? null : order.getStatus().name());
        payload.put("paymentStatus", order.getPaymentStatus() == null ? null : order.getPaymentStatus().name());
        Rider rider = order.getAssignedRider();
        if (rider != null && rider.getCurrentLocation() != null) {
            Map<String, Object> location = new LinkedHashMap<>();
            location.put("lat", rider.getCurrentLocation().getY());
            location.put("lng", rider.getCurrentLocation().getX());
            payload.put("rider_location", location);
            payload.put("eta_minutes", calculateEtaMinutes(rider.getCurrentLocation(), order.getDeliveryLocation()));
        } else {
            payload.put("rider_location", null);
            payload.put("eta_minutes", null);
        }
        payload.put("timestamp", Instant.now().toString());
        return payload;
    }

    public static Integer calculateEtaMinutes(Point from, Point to) {
        if (from == null || to == null) {
            return null;
        }
        double distanceKm = haversineKm(from.getY(), from.getX(), to.getY(), to.getX());
        long minutes = Math.round(distanceKm / SPEED_KMH * 60.0);
        return (int) Math.max(1L, minutes);
    }

    private static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return EARTH_RADIUS_KM * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private void remove(Long orderId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> emitters = emittersByOrder.get(orderId);
        if (emitters != null) {
            emitters.remove(emitter);
            if (emitters.isEmpty()) {
                emittersByOrder.remove(orderId);
            }
        }
        log.debug("Removed SSE emitter for order {}", orderId);
    }
}
