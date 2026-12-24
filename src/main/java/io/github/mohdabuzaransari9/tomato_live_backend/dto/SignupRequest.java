package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record SignupRequest(
        @NotBlank(message = "Name is required") String name,
        @NotBlank(message = "Email is required") @Email(message = "Email must be valid") String email,
        @NotBlank(message = "Password is required") String password,
        Role role
) {
}
