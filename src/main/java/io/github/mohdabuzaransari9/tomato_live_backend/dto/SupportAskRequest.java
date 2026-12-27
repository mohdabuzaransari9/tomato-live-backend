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
public class SupportAskRequest {

    @JsonAlias({"message", "prompt", "query"})
    @NotBlank(message = "Question is required")
    private String question;

    @JsonAlias({"order_id", "orderID"})
    private Long orderId;
}
