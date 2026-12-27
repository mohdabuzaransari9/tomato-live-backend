package io.github.mohdabuzaransari9.tomato_live_backend.repositories;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Offer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OfferStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface OfferRepository extends JpaRepository<Offer, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Offer o where o.id = :id")
    Optional<Offer> findByIdForUpdate(@Param("id") Long id);

    List<Offer> findByRiderAndStatusOrderByExpiresAtAsc(Rider rider, OfferStatus status);

    List<Offer> findByStatusAndExpiresAtBefore(OfferStatus status, Instant expiresAt);

    List<Offer> findByOrderAndStatus(Order order, OfferStatus status);

    boolean existsByOrderAndRider(Order order, Rider rider);

    boolean existsByOrderAndStatus(Order order, OfferStatus status);

    boolean existsByOrderAndRiderAndStatus(Order order, Rider rider, OfferStatus status);
}
