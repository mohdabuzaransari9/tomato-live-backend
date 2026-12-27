package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class OrderItemRequest {

    @JsonAlias({"item_name", "itemName"})
    private String name;

    @JsonAlias({"qty"})
    @Min(value = 1, message = "Quantity must be at least 1")
    private Integer quantity;

    @JsonAlias({"unit_price", "unitPrice"})
    @DecimalMin(value = "0.0", inclusive = true, message = "Price cannot be negative")
    private BigDecimal price;
}
