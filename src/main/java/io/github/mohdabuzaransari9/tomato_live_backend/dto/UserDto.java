package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.Role;

import java.util.Set;

public record UserDto(
        Long id,
        String name,
        String email,
        Set<Role> roles
) {
    public static UserDto from(User user) {
        return new UserDto(user.getId(), user.getName(), user.getEmail(), user.getRoles());
    }
}
