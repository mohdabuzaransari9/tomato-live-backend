package io.github.mohdabuzaransari9.tomato_live_backend.services.impl;

import io.github.mohdabuzaransari9.tomato_live_backend.dto.LocationRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.RiderLocationResponse;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Offer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OfferStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OrderStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.Role;
import io.github.mohdabuzaransari9.tomato_live_backend.exceptions.ConflictException;
import io.github.mohdabuzaransari9.tomato_live_backend.exceptions.ResourceNotFoundException;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OfferRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OrderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RiderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.services.RiderService;
import io.github.mohdabuzaransari9.tomato_live_backend.tracking.TrackingService;
import io.github.mohdabuzaransari9.tomato_live_backend.utils.GeometryUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class RiderServiceImpl implements RiderService {

    private final RiderRepository riderRepository;
    private final OfferRepository offerRepository;
    private final OrderRepository orderRepository;
    private final TrackingService trackingService;

    @Override
    @Transactional
    public RiderLocationResponse updateLocation(Long riderPathId, LocationRequest request, User principal) {
        Rider rider = resolveRider(riderPathId, principal);
        rider.setCurrentLocation(GeometryUtil.createPoint(request.getLat(), request.getLng()));
        rider.setLastLocationAt(Instant.now());
        rider.setAvailable(true);
        List<Order> activeOrders = orderRepository.findByAssignedRiderAndStatusIn(
                rider, List.of(OrderStatus.READY, OrderStatus.PICKED_UP));
        activeOrders.forEach(trackingService::publishAfterCommit);
        return RiderLocationResponse.from(rider);
    }

    @Override
    @Transactional
    public List<Offer> getOffers(Long riderPathId, User principal) {
        Rider rider = resolveRider(riderPathId, principal);
        List<Offer> pending = offerRepository.findByRiderAndStatusOrderByExpiresAtAsc(rider, OfferStatus.PENDING);
        Instant now = Instant.now();
        List<Offer> valid = new ArrayList<>();
        List<Offer> expired = new ArrayList<>();
        for (Offer offer : pending) {
            if (offer.getExpiresAt() != null && !offer.getExpiresAt().isAfter(now)) {
                offer.setStatus(OfferStatus.EXPIRED);
                expired.add(offer);
            } else {
                valid.add(offer);
            }
        }
        if (!expired.isEmpty()) {
            offerRepository.saveAll(expired);
        }
        return valid;
    }

    @Override
    @Transactional
    public Order acceptOffer(Long riderPathId, Long offerId, User principal) {
        Rider resolvedRider = resolveRider(riderPathId, principal);

        Offer peek = offerRepository.findById(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Offer not found with id: " + offerId));
        Order order = orderRepository.findByIdForUpdate(peek.getOrder().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + peek.getOrder().getId()));
        Offer offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Offer not found with id: " + offerId));
        Rider rider = riderRepository.findByIdForUpdate(resolvedRider.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Rider not found with id: " + riderPathId));

        if (!offer.getRider().getId().equals(rider.getId())) {
            throw new AccessDeniedException("Rider can only accept own offers");
        }
        if (offer.getStatus() != OfferStatus.PENDING) {
            throw new ConflictException("Offer is no longer pending");
        }
        if (offer.getExpiresAt() != null && offer.getExpiresAt().isBefore(Instant.now())) {
            throw new ConflictException("Offer has expired");
        }
        if (order.getStatus() != OrderStatus.READY) {
            throw new ConflictException("Order is not ready for assignment");
        }
        if (order.getAssignedRider() != null) {
            throw new ConflictException("Order is already assigned to a rider");
        }
        if (!rider.isAvailable()) {
            throw new ConflictException("Rider is not available");
        }
        long activeOrders = orderRepository.countByAssignedRiderAndStatusIn(
                rider, List.of(OrderStatus.READY, OrderStatus.PICKED_UP));
        if (activeOrders >= rider.getCapacity()) {
            throw new ConflictException("Rider has reached capacity");
        }

        order.setAssignedRider(rider);
        offer.setStatus(OfferStatus.ACCEPTED);
        offerRepository.save(offer);
        for (Offer other : offerRepository.findByOrderAndStatus(order, OfferStatus.PENDING)) {
            other.setStatus(OfferStatus.EXPIRED);
            offerRepository.save(other);
        }
        trackingService.publishAfterCommit(order);
        return order;
    }

    private Rider resolveRider(Long riderPathId, User principal) {
        if (principal.getRoles() != null && principal.getRoles().contains(Role.ADMIN)) {
            return riderRepository.findById(riderPathId)
                    .or(() -> riderRepository.findByUserId(riderPathId))
                    .orElseThrow(() -> new ResourceNotFoundException("Rider not found with id: " + riderPathId));
        }
        Rider rider = riderRepository.findByUser(principal)
                .orElseThrow(() -> new AccessDeniedException("Only riders can perform this action"));
        if (!rider.getId().equals(riderPathId) && !principal.getId().equals(riderPathId)) {
            throw new AccessDeniedException("Rider can only act for itself");
        }
        return rider;
    }
}
