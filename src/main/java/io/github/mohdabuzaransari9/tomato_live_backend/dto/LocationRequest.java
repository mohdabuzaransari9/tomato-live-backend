package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class LocationRequest {

    @JsonAlias({"latitude"})
    @NotNull(message = "Latitude is required")
    private Double lat;

    @JsonAlias({"longitude", "lon", "lng"})
    @NotNull(message = "Longitude is required")
    private Double lng;
}
