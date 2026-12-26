package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class EvalActorsRequest {

    private Integer riders;

    private Integer restaurants;

    private Integer customers;

    private Near near;

    @JsonAlias({"rider_capacity", "riderCapacity"})
    private Integer riderCapacity;

    @Getter
    @Setter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Near {
        private Double lat;
        private Double lng;
    }
}
