package com.sentinelapi.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RateLimitingFilter extends OncePerRequestFilter {

    private static final Pattern SCAN_ENDPOINT_PATTERN =
            Pattern.compile("^/api/v1/sources/[^/]+/scan$");

    private final LettuceBasedProxyManager<String> proxyManager;
    private final ObjectMapper objectMapper;
    private final long scanCapacity;
    private final long scanRefillSeconds;

    public RateLimitingFilter(
            LettuceBasedProxyManager<String> proxyManager,
            ObjectMapper objectMapper,
            @Value("${sentinel.rate-limit.scan-capacity:5}") long scanCapacity,
            @Value("${sentinel.rate-limit.scan-refill-seconds:60}") long scanRefillSeconds) {
        this.proxyManager = proxyManager;
        this.objectMapper = objectMapper;
        this.scanCapacity = scanCapacity;
        this.scanRefillSeconds = scanRefillSeconds;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !("POST".equalsIgnoreCase(request.getMethod())
                && SCAN_ENDPOINT_PATTERN.matcher(request.getRequestURI()).matches());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String clientIp = resolveClientIp(request);
        String key = "sentinel:ratelimit:scan:" + clientIp + ":" + request.getRequestURI();

        Bucket bucket = proxyManager.getProxy(key, () -> BucketConfiguration.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(scanCapacity)
                        .refillGreedy(scanCapacity, Duration.ofSeconds(scanRefillSeconds))
                        .build())
                .build());

        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        response.setHeader("X-Rate-Limit-Remaining", String.valueOf(probe.getRemainingTokens()));

        if (probe.isConsumed()) {
            filterChain.doFilter(request, response);
            return;
        }

        long waitForRefillSeconds = Math.max(1, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()));
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", String.valueOf(waitForRefillSeconds));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.TOO_MANY_REQUESTS,
                "Rate limit exceeded for manual scans. Retry in " + waitForRefillSeconds + " seconds.");
        objectMapper.writeValue(response.getOutputStream(), problem);
    }

    private String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }
}
