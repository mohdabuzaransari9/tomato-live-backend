package io.github.mohdabuzaransari9.tomato_live_backend;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mohdabuzaransari9.tomato_live_backend.controllers.EvalController;
import io.github.mohdabuzaransari9.tomato_live_backend.dto.EvalActorsRequest;
import io.github.mohdabuzaransari9.tomato_live_backend.exceptions.ResourceNotFoundException;
import io.github.mohdabuzaransari9.tomato_live_backend.services.EvalService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "eval.enabled=true")
class EvalActorsTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private EvalService evalService;

    @Test
    void createActorsReturnsIdsTokensAndCapacity() throws Exception {
        String body = """
                {"riders":2,"restaurants":1,"customers":2,"near":{"lat":28.61,"lng":77.20},"rider_capacity":3}
                """;
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.riders.length()").value(2))
                .andExpect(MockMvcResultMatchers.jsonPath("$.riders[0].capacity").value(3))
                .andExpect(MockMvcResultMatchers.jsonPath("$.restaurants.length()").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$.customers.length()").value(2))
                .andReturn();

        var response = objectMapper.readTree(result.getResponse().getContentAsString());
        String riderToken = response.get("riders").get(0).get("token").asText();
        assertTrue(!riderToken.isBlank());

        // A token issued for an eval rider must pass security on a protected route.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/orders/999999")
                        .header("Authorization", "Bearer " + riderToken))
                .andExpect(MockMvcResultMatchers.status().isNotFound());
    }

    @Test
    void disabledEvalControllerReturnsNotFound() {
        EvalController disabledController = new EvalController(evalService, false);
        EvalActorsRequest request = new EvalActorsRequest();
        ResourceNotFoundException ex = assertThrows(ResourceNotFoundException.class,
                () -> disabledController.createActors(request));
        assertEquals("Eval endpoints are disabled", ex.getMessage());
    }
}
