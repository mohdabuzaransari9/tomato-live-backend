package io.github.mohdabuzaransari9.tomato_live_backend.controllers;

import io.github.mohdabuzaransari9.tomato_live_backend.dto.LoginRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.LoginResponse;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.SignupRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.UserDto;
import io.github.mohdabuzaransari9.tomato_live_backend.services.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/signup")
    public ResponseEntity<UserDto> signup(@RequestBody @Valid SignupRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.signup(request));
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@RequestBody @Valid LoginRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }
}
