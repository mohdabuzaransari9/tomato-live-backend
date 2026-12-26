package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import java.util.List;

public record EvalActorsResponse(
        List<RiderActor> riders,
        List<Actor> restaurants,
        List<Actor> customers
) {
    public record RiderActor(Long id, String token, int capacity) {
    }

    public record Actor(Long id, String token) {
    }
}
