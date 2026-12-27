package io.github.mohammadm01.ismtimetables.identity.infrastructure;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Bounded, application-local Token Bucket rate limiter for anonymous authentication endpoints.
 * <p>
 * Limitation: in-memory state is local to one JVM instance and does NOT coordinate across
 * multiple API replicas. Uses an injectable {@link Clock} for deterministic testing without sleeps.
 */
@Component
public class AuthRateLimiter {

    private final AuthProperties.RateLimitSettings settings;
    private final Clock clock;
    private final boolean trustForwardedHeaders;
    private final Map<String, Bucket> buckets = new LinkedHashMap<>(256, 0.75f, true);

    public AuthRateLimiter(AuthProperties props, Clock clock) {
        this.settings = props.rateLimit();
        this.clock = clock;
        this.trustForwardedHeaders = props.trustForwardedHeaders();
    }

    public RateLimitDecision checkLogin(String normalizedEmail, HttpServletRequest request) {
        String clientIp = resolveClientIp(request);
        RateLimitDecision perIp = consume(
                "login_ip:" + clientIp,
                settings.loginPerIpCapacity(),
                settings.loginPerIpRefillPeriod()
        );
        if (!perIp.allowed()) {
            return perIp;
        }
        return consume(
                "login_email_ip:" + normalizedEmail + "|" + clientIp,
                settings.loginPerEmailIpCapacity(),
                settings.loginPerEmailIpRefillPeriod()
        );
    }

    public RateLimitDecision checkRegister(HttpServletRequest request) {
        return consume(
                "register_ip:" + resolveClientIp(request),
                settings.registerPerIpCapacity(),
                settings.registerPerIpRefillPeriod()
        );
    }

    public RateLimitDecision checkCsrf(HttpServletRequest request) {
        return consume(
                "csrf_ip:" + resolveClientIp(request),
                settings.csrfPerIpCapacity(),
                settings.csrfPerIpRefillPeriod()
        );
    }

    public String resolveClientIp(HttpServletRequest request) {
        if (trustForwardedHeaders) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                int comma = forwarded.indexOf(',');
                String first = (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
                if (!first.isEmpty() && first.length() <= 64) {
                    return first;
                }
            }
        }
        String remote = request.getRemoteAddr();
        return remote == null || remote.isBlank() ? "unknown" : remote;
    }

    synchronized RateLimitDecision consume(String key, int capacity, Duration refillPeriod) {
        long nowNanos = clock.instant().toEpochMilli() * 1_000_000L;
        long refillPeriodNanos = Math.max(1L, refillPeriod.toMillis()) * 1_000_000L;
        double tokensPerNano = (double) capacity / refillPeriodNanos;

        Bucket bucket = buckets.get(key);
        if (bucket == null) {
            evictIfAtCapacity();
            bucket = new Bucket(capacity, nowNanos);
            buckets.put(key, bucket);
        } else {
            long elapsed = Math.max(0L, nowNanos - bucket.lastRefillNanos);
            double refilled = bucket.tokens + (elapsed * tokensPerNano);
            bucket.tokens = Math.min(capacity, refilled);
            bucket.lastRefillNanos = nowNanos;
        }

        if (bucket.tokens >= 1.0) {
            bucket.tokens -= 1.0;
            return new RateLimitDecision(true, 0L);
        }

        double missing = 1.0 - bucket.tokens;
        long waitMillis = (long) Math.ceil(missing / (tokensPerNano * 1_000_000.0));
        long retryAfterSeconds = Math.max(1L, (long) Math.ceil(waitMillis / 1000.0));
        return new RateLimitDecision(false, retryAfterSeconds);
    }

    private void evictIfAtCapacity() {
        while (buckets.size() >= settings.maxBuckets()) {
            Iterator<Map.Entry<String, Bucket>> it = buckets.entrySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            } else {
                break;
            }
        }
    }

    int currentBucketCount() {
        synchronized (this) {
            return buckets.size();
        }
    }

    private static final class Bucket {
        double tokens;
        long lastRefillNanos;

        Bucket(double tokens, long lastRefillNanos) {
            this.tokens = tokens;
            this.lastRefillNanos = lastRefillNanos;
        }
    }

    public record RateLimitDecision(boolean allowed, long retryAfterSeconds) {
    }
}
