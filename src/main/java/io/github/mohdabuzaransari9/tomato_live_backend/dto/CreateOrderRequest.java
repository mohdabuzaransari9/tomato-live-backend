package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class CreateOrderRequest {

    @JsonAlias({"customer_id", "customerID"})
    private Long customerId;

    @JsonAlias({"restaurant_id", "restaurantID", "restaurant"})
    @NotNull(message = "Restaurant id is required")
    private Long restaurantId;

    @JsonAlias({"order_items", "line_items"})
    @NotEmpty(message = "Order must contain at least one item")
    @Valid
    private List<OrderItemRequest> items;

    @JsonAlias({"total_amount", "amount"})
    private BigDecimal total;

    @JsonAlias({"delivery_lat", "deliveryLatitude"})
    private Double deliveryLat;

    @JsonAlias({"delivery_lng", "delivery_lon", "deliveryLongitude"})
    private Double deliveryLng;

    private Double lat;

    private Double lng;

    @JsonAlias({"delivery_location", "delivery_address", "customer_location", "dropoff_location", "drop_off_location"})
    private JsonNode deliveryLocation;

    private JsonNode customerLocation;
}
