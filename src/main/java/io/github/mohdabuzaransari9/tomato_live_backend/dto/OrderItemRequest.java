package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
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
    private Integer quantity;

    @JsonAlias({"unit_price", "unitPrice"})
    private BigDecimal price;
}
