package io.github.mohdabuzaransari9.tomato_live_backend.services;

import io.github.mohdabuzaransari9.tomato_live_backend.dto.EvalActorsRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.EvalActorsResponse;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Customer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Restaurant;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.Role;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.CustomerRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RestaurantRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RiderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.UserRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.security.JwtService;
import io.github.mohdabuzaransari9.tomato_live_backend.utils.GeometryUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EvalService {

    private final UserRepository userRepository;
    private final CustomerRepository customerRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    @Transactional
    public EvalActorsResponse createActors(EvalActorsRequest request) {
        int riderCount = positiveOrZero(request.getRiders());
        int restaurantCount = positiveOrZero(request.getRestaurants());
        int customerCount = positiveOrZero(request.getCustomers());
        int capacity = request.getRiderCapacity() == null || request.getRiderCapacity() <= 0
                ? 2 : request.getRiderCapacity();
        double baseLat = request.getNear() != null && request.getNear().getLat() != null
                ? request.getNear().getLat() : 28.61;
        double baseLng = request.getNear() != null && request.getNear().getLng() != null
                ? request.getNear().getLng() : 77.20;

        String passwordHash = passwordEncoder.encode("eval-password");

        List<EvalActorsResponse.RiderActor> riders = new ArrayList<>();
        for (int i = 0; i < riderCount; i++) {
            User user = saveUser("Eval Rider " + i, Role.RIDER, passwordHash);
            String token = jwtService.generateToken(user);
            Rider rider = riderRepository.save(Rider.builder()
                    .user(user)
                    .currentLocation(GeometryUtil.createPoint(baseLat + i * 0.001, baseLng))
                    .lastLocationAt(Instant.now())
                    .capacity(capacity)
                    .available(true)
                    .rating(0.0)
                    .build());
            riders.add(new EvalActorsResponse.RiderActor(rider.getId(), token, capacity));
        }

        List<EvalActorsResponse.Actor> restaurants = new ArrayList<>();
        for (int i = 0; i < restaurantCount; i++) {
            User user = saveUser("Eval Restaurant " + i, Role.RESTAURANT, passwordHash);
            String token = jwtService.generateToken(user);
            Restaurant restaurant = restaurantRepository.save(Restaurant.builder()
                    .user(user)
                    .name("Eval Restaurant " + i)
                    .location(GeometryUtil.createPoint(baseLat, baseLng))
                    .open(true)
                    .rating(0.0)
                    .build());
            restaurants.add(new EvalActorsResponse.Actor(restaurant.getId(), token));
        }

        List<EvalActorsResponse.Actor> customers = new ArrayList<>();
        for (int i = 0; i < customerCount; i++) {
            User user = saveUser("Eval Customer " + i, Role.CUSTOMER, passwordHash);
            String token = jwtService.generateToken(user);
            Customer customer = customerRepository.save(Customer.builder()
                    .user(user)
                    .rating(0.0)
                    .build());
            customers.add(new EvalActorsResponse.Actor(customer.getId(), token));
        }

        return new EvalActorsResponse(riders, restaurants, customers);
    }

    private User saveUser(String name, Role role, String passwordHash) {
        return userRepository.save(User.builder()
                .name(name)
                .email("eval-" + role.name().toLowerCase() + "-" + UUID.randomUUID() + "@example.com")
                .passwordHash(passwordHash)
                .roles(Set.of(role))
                .build());
    }

    private int positiveOrZero(Integer value) {
        if (value == null) {
            return 0;
        }
        if (value < 0) {
            throw new IllegalArgumentException("Actor counts cannot be negative");
        }
        if (value > 500) {
            throw new IllegalArgumentException("Actor count exceeds maximum of 500");
        }
        return value;
    }
}
