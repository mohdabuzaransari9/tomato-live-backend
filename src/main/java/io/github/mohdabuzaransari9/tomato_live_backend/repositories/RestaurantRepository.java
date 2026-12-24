package io.github.mohdabuzaransari9.tomato_live_backend.repositories;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Restaurant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RestaurantRepository extends JpaRepository<Restaurant, Long> {
}
