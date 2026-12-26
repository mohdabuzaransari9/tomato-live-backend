package io.github.mohdabuzaransari9.tomato_live_backend;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.mohdabuzaransari9.tomato_live_backend.security.RateLimitFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateLimitFilterTest {

    @Test
    void allowsUpToLimitThenReturns429() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        RateLimitFilter filter = new RateLimitFilter(objectMapper);
        ReflectionTestUtils.setField(filter, "authLimitPerMinute", 3);

        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest request = loginRequest("203.0.113.1");
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(request, response, chain);
            assertEquals(200, response.getStatus());
            assertNotNull(chain.getRequest());
        }

        MockHttpServletRequest blockedRequest = loginRequest("203.0.113.1");
        MockHttpServletResponse blockedResponse = new MockHttpServletResponse();
        MockFilterChain blockedChain = new MockFilterChain();
        filter.doFilter(blockedRequest, blockedResponse, blockedChain);
        assertEquals(429, blockedResponse.getStatus());
        assertTrue(blockedResponse.getContentAsString().contains("RATE_LIMITED"));
        assertNull(blockedChain.getRequest());

        // A different client IP has its own bucket and still passes.
        MockHttpServletRequest otherRequest = loginRequest("203.0.113.2");
        MockHttpServletResponse otherResponse = new MockHttpServletResponse();
        MockFilterChain otherChain = new MockFilterChain();
        filter.doFilter(otherRequest, otherResponse, otherChain);
        assertEquals(200, otherResponse.getStatus());
    }

    private MockHttpServletRequest loginRequest(String remoteAddr) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");
        request.setRemoteAddr(remoteAddr);
        return request;
    }
}
