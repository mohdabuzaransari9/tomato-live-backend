package io.github.mohdabuzaransari9.tomato_live_backend.repositories;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Restaurant;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface RestaurantRepository extends JpaRepository<Restaurant, Long> {

    Optional<Restaurant> findByUser(User user);

    Optional<Restaurant> findByUserId(Long userId);
}
