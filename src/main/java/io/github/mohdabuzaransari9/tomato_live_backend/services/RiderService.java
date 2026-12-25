package io.github.mohdabuzaransari9.tomato_live_backend.services;

import io.github.mohdabuzaransari9.tomato_live_backend.dto.LocationRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.RiderLocationResponse;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Offer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;

import java.util.List;

public interface RiderService {

    RiderLocationResponse updateLocation(Long riderPathId, LocationRequest request, User principal);

    List<Offer> getOffers(Long riderPathId, User principal);

    Order acceptOffer(Long riderPathId, Long offerId, User principal);
}
