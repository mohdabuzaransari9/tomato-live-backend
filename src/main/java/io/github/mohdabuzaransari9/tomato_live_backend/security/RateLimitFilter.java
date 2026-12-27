package io.github.mohdabuzaransari9.tomato_live_backend.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mohdabuzaransari9.tomato_live_backend.advices.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class RateLimitFilter extends OncePerRequestFilter {

    @Value("${rate-limit.auth-per-minute:100}")
    private int authLimitPerMinute;

    @Value("${rate-limit.order-create-per-minute:600}")
    private int orderCreateLimitPerMinute;

    @Value("${rate-limit.location-per-minute:6000}")
    private int locationLimitPerMinute;

    @Value("${rate-limit.read-per-minute:3000}")
    private int readLimitPerMinute;

    @Value("${rate-limit.write-per-minute:1000}")
    private int writeLimitPerMinute;

    private final ObjectMapper objectMapper;
    private final Map<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    public RateLimitFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        String group = groupOf(request.getMethod(), path);
        int limit = limitFor(group);
        if (buckets.size() > 10_000) {
            buckets.clear();
        }
        String key = group + ":" + clientIp(request);
        TokenBucket bucket = buckets.computeIfAbsent(key, ignored -> new TokenBucket(limit));

        if (!bucket.tryAcquire(limit)) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
            response.setHeader("X-RateLimit-Remaining", "0");
            response.setHeader("Retry-After", "1");
            ApiError error = ApiError.builder()
                    .status(HttpStatus.TOO_MANY_REQUESTS.value())
                    .code("RATE_LIMITED")
                    .message("Too many requests, please try again shortly")
                    .build();
            objectMapper.writeValue(response.getWriter(), error);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private String clientIp(HttpServletRequest request) {
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            return forwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private String groupOf(String method, String path) {
        if (path.startsWith("/api/auth/")) {
            return "auth";
        }
        if (path.contains("/location")) {
            return "location";
        }
        if ("POST".equals(method) && path.equals("/api/orders")) {
            return "order-create";
        }
        if ("GET".equals(method)) {
            return "read";
        }
        return "write";
    }

    private int limitFor(String group) {
        return switch (group) {
            case "auth" -> authLimitPerMinute;
            case "location" -> locationLimitPerMinute;
            case "order-create" -> orderCreateLimitPerMinute;
            case "read" -> readLimitPerMinute;
            default -> writeLimitPerMinute;
        };
    }

    private static class TokenBucket {

        private double tokens;
        private long lastRefillNanos;

        TokenBucket(int capacity) {
            this.tokens = capacity;
            this.lastRefillNanos = System.nanoTime();
        }

        synchronized boolean tryAcquire(int capacity) {
            refill(capacity);
            if (tokens >= 1.0) {
                tokens -= 1.0;
                return true;
            }
            return false;
        }

        private void refill(int capacity) {
            long now = System.nanoTime();
            double elapsedSeconds = (now - lastRefillNanos) / 1_000_000_000.0;
            tokens = Math.min(capacity, tokens + elapsedSeconds * (capacity / 60.0));
            lastRefillNanos = now;
        }
    }
}
