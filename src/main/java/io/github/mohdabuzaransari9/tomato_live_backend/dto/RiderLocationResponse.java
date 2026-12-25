package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;

import java.time.Instant;

public record RiderLocationResponse(
        Long riderId,
        double lat,
        double lng,
        Instant lastLocationAt,
        boolean available,
        int capacity
) {
    public static RiderLocationResponse from(Rider rider) {
        return new RiderLocationResponse(
                rider.getId(),
                rider.getCurrentLocation().getY(),
                rider.getCurrentLocation().getX(),
                rider.getLastLocationAt(),
                rider.isAvailable(),
                rider.getCapacity());
    }
}
