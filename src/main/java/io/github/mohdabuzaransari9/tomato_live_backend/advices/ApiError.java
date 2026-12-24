package io.github.mohdabuzaransari9.tomato_live_backend.advices;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApiError {

    @Builder.Default
    private Instant timestamp = Instant.now();

    private int status;

    private String code;

    private String message;

    @Builder.Default
    private List<String> subErrors = new ArrayList<>();
}
