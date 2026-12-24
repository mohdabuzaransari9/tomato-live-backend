package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.Role;

import java.util.Set;

public record LoginResponse(
        String accessToken,
        String tokenType,
        Long userId,
        String email,
        Set<Role> roles
) {
}
