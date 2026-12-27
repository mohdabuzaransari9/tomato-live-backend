package io.github.mohdabuzaransari9.tomato_live_backend.repositories;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import org.locationtech.jts.geom.Point;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface RiderRepository extends JpaRepository<Rider, Long> {

    Optional<Rider> findByUser(User user);

    Optional<Rider> findByUserId(Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Rider r where r.id = :id")
    Optional<Rider> findByIdForUpdate(@Param("id") Long id);

    @Query(value = "SELECT r.* FROM riders r " +
            "WHERE r.available = true AND r.current_location IS NOT NULL " +
            "AND r.last_location_at > :onlineSince " +
            "AND ST_DWithin(r.current_location, :pickupPoint, :radiusDegrees) " +
            "ORDER BY ST_Distance(r.current_location, :pickupPoint) ASC " +
            "LIMIT 20", nativeQuery = true)
    List<Rider> findNearestAvailable(@Param("pickupPoint") Point pickupPoint,
                                     @Param("radiusDegrees") double radiusDegrees,
                                     @Param("onlineSince") Instant onlineSince);
}
