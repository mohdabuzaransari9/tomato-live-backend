package io.github.mohdabuzaransari9.tomato_live_backend.controllers;

import io.github.mohdabuzaransari9.tomato_live_backend.dto.LocationRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.OrderResponse;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.RiderLocationResponse;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Offer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.services.RiderService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/riders")
@RequiredArgsConstructor
public class RiderController {

    private final RiderService riderService;

    @PostMapping("/{id}/location")
    public ResponseEntity<RiderLocationResponse> updateLocation(
            @PathVariable Long id,
            @RequestBody @Valid LocationRequest request,
            @AuthenticationPrincipal User principal) {
        return ResponseEntity.ok(riderService.updateLocation(id, request, principal));
    }

    @GetMapping("/{id}/offers")
    public ResponseEntity<Map<String, Object>> getOffers(
            @PathVariable Long id,
            @AuthenticationPrincipal User principal) {
        List<Offer> offers = riderService.getOffers(id, principal);
        List<Map<String, Object>> offerViews = offers.stream().map(offer -> {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("offer_id", offer.getId());
            view.put("order_id", offer.getOrder().getId());
            return view;
        }).toList();
        return ResponseEntity.ok(Map.of("offers", offerViews));
    }

    @PostMapping("/{id}/offers/{offerId}/accept")
    public ResponseEntity<OrderResponse> acceptOffer(
            @PathVariable Long id,
            @PathVariable Long offerId,
            @AuthenticationPrincipal User principal) {
        Order order = riderService.acceptOffer(id, offerId, principal);
        return ResponseEntity.ok(OrderResponse.from(order));
    }
}
