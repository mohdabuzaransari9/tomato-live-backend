package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record EvalActorsResponse(
        List<RiderActor> riders,
        List<Actor> restaurants,
        List<Actor> customers
) {
    public record RiderActor(Long id, String token, int capacity) {
        @JsonProperty("rider_id")
        public Long riderId() {
            return id;
        }
    }

    public record Actor(Long id, String token) {
    }
}
