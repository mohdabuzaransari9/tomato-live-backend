package io.github.mohdabuzaransari9.tomato_live_backend.services;

import io.github.mohdabuzaransari9.tomato_live_backend.dto.LoginRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.LoginResponse;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.SignupRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.UserDto;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Customer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Restaurant;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.Role;
import io.github.mohdabuzaransari9.tomato_live_backend.exceptions.ConflictException;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.CustomerRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RestaurantRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RiderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.UserRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.security.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final CustomerRepository customerRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;

    @Transactional
    public UserDto signup(SignupRequest request) {
        if (userRepository.findByEmail(request.email()).isPresent()) {
            throw new ConflictException("User already exists with email " + request.email());
        }
        Role role = request.role() == null ? Role.CUSTOMER : request.role();
        if (role == Role.ADMIN) {
            throw new IllegalArgumentException("ADMIN role cannot be self-registered");
        }
        User user = User.builder()
                .name(request.name())
                .email(request.email())
                .passwordHash(passwordEncoder.encode(request.password()))
                .roles(Set.of(role))
                .build();
        User savedUser = userRepository.save(user);

        switch (role) {
            case CUSTOMER -> customerRepository.save(Customer.builder().user(savedUser).rating(0.0).build());
            case RESTAURANT -> restaurantRepository.save(Restaurant.builder()
                    .user(savedUser).name(request.name()).open(false).rating(0.0).build());
            case RIDER -> riderRepository.save(Rider.builder()
                    .user(savedUser).capacity(2).available(false).rating(0.0).build());
            case ADMIN -> {
            }
        }
        return UserDto.from(savedUser);
    }

    public LoginResponse login(LoginRequest request) {
        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.email(), request.password()));
        User user = (User) authentication.getPrincipal();
        String token = jwtService.generateToken(user);
        return new LoginResponse(token, "Bearer", user.getId(), user.getEmail(), user.getRoles());
    }
}
