package io.github.mohdabuzaransari9.tomato_live_backend.services;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Offer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OfferStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OrderStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OfferRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OrderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RiderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.locationtech.jts.geom.Point;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class OfferService {

    // ~10 km expressed in degrees for the SRID 4326 planar ST_DWithin check.
    private static final double RADIUS_DEGREES = 0.09;
    private static final long OFFER_TTL_SECONDS = 30;
    private static final long ONLINE_WINDOW_SECONDS = 60;

    private final OrderRepository orderRepository;
    private final RiderRepository riderRepository;
    private final OfferRepository offerRepository;

    @Transactional
    public Optional<Offer> createOfferForOrder(Long orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.READY || order.getAssignedRider() != null) {
            return Optional.empty();
        }
        if (offerRepository.existsByOrderAndStatus(order, OfferStatus.PENDING)) {
            return Optional.empty();
        }
        Point pickupPoint = order.getRestaurant().getLocation() != null
                ? order.getRestaurant().getLocation()
                : order.getDeliveryLocation();
        if (pickupPoint == null) {
            return Optional.empty();
        }
        Instant onlineSince = Instant.now().minusSeconds(ONLINE_WINDOW_SECONDS);
        List<Rider> candidates = riderRepository.findNearestAvailable(pickupPoint, RADIUS_DEGREES, onlineSince);
        List<Rider> untried = new ArrayList<>();
        List<Rider> tried = new ArrayList<>();
        for (Rider candidate : candidates) {
            if (offerRepository.existsByOrderAndRider(order, candidate)) {
                tried.add(candidate);
            } else {
                untried.add(candidate);
            }
        }
        List<Rider> orderedCandidates = new ArrayList<>(untried);
        orderedCandidates.addAll(tried);
        for (Rider candidate : orderedCandidates) {
            long activeOrders = orderRepository.countByAssignedRiderAndStatusIn(
                    candidate, List.of(OrderStatus.READY, OrderStatus.PICKED_UP));
            if (activeOrders >= candidate.getCapacity()) {
                continue;
            }
            Offer offer = Offer.builder()
                    .order(order)
                    .rider(candidate)
                    .status(OfferStatus.PENDING)
                    .expiresAt(Instant.now().plusSeconds(OFFER_TTL_SECONDS))
                    .build();
            Offer saved = offerRepository.save(offer);
            log.info("Created offer {} for order {} to rider {}", saved.getId(), order.getId(), candidate.getId());
            return Optional.of(saved);
        }
        return Optional.empty();
    }

    @Transactional
    public void cancelPendingOffers(Order order) {
        List<Offer> pending = offerRepository.findByOrderAndStatus(order, OfferStatus.PENDING);
        for (Offer offer : pending) {
            offer.setStatus(OfferStatus.EXPIRED);
        }
        if (!pending.isEmpty()) {
            offerRepository.saveAll(pending);
        }
    }

    @Transactional
    public void expireOffers() {
        List<Offer> expired = offerRepository.findByStatusAndExpiresAtBefore(OfferStatus.PENDING, Instant.now());
        for (Offer offer : expired) {
            offer.setStatus(OfferStatus.EXPIRED);
            log.info("Expired offer {} for order {}", offer.getId(), offer.getOrder().getId());
        }
        if (!expired.isEmpty()) {
            offerRepository.saveAll(expired);
        }
    }
}
