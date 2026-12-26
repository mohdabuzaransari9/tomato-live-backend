package io.github.mohdabuzaransari9.tomato_live_backend.repositories;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Customer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {

    Optional<Order> findByIdempotencyKeyAndCustomer(String idempotencyKey, Customer customer);

    @EntityGraph(attributePaths = {"assignedRider"})
    Optional<Order> findWithAssignedRiderById(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") Long id);

    List<Order> findByStatusAndAssignedRiderIsNullOrderByCreatedAtAsc(OrderStatus status);

    long countByAssignedRiderAndStatusIn(Rider assignedRider, Collection<OrderStatus> statuses);

    List<Order> findByAssignedRiderAndStatusIn(Rider assignedRider, Collection<OrderStatus> statuses);

    Optional<Order> findFirstByCustomerOrderByCreatedAtDesc(Customer customer);

    Optional<Order> findFirstByAssignedRiderOrderByUpdatedAtDesc(Rider assignedRider);
}
