package io.github.mohdabuzaransari9.tomato_live_backend.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class StatusUpdateRequest {

    @JsonAlias({"to", "new_status", "target_status", "newStatus"})
    @NotBlank(message = "Status is required")
    private String status;

    private String reason;
}
