package io.github.mohammadm01.ismtimetables.identity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Deterministic unit tests for bounded Token Bucket rate limiting (checks #47-#49).
 * Uses a mutable clock instead of {@code Thread.sleep}.
 */
class AuthRateLimiterTest {

    @Test
    void enforcesLoginLimitAndRefillsAfterWindow() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-27T10:00:00Z"));
        AuthRateLimiter limiter = new AuthRateLimiter(testProps(false, 20), clock);
        MockHttpServletRequest req = requestFrom("198.51.100.10");

        assertThat(limiter.checkLogin("principal@example.edu", req).allowed()).isTrue();
        assertThat(limiter.checkLogin("principal@example.edu", req).allowed()).isTrue();

        AuthRateLimiter.RateLimitDecision blocked = limiter.checkLogin("principal@example.edu", req);
        assertThat(blocked.allowed()).isFalse();
        assertThat(blocked.retryAfterSeconds()).isPositive();

        // Advance clock by one full refill period; request should recover.
        clock.advance(Duration.ofSeconds(60));
        assertThat(limiter.checkLogin("principal@example.edu", req).allowed()).isTrue();
    }

    @Test
    void ignoresSpoofedForwardedForWhenNotTrusted() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-27T10:00:00Z"));
        AuthRateLimiter untrusted = new AuthRateLimiter(testProps(false, 20), clock);

        MockHttpServletRequest req1 = requestFrom("198.51.100.20");
        req1.addHeader("X-Forwarded-For", "203.0.113.1");
        MockHttpServletRequest req2 = requestFrom("198.51.100.20");
        req2.addHeader("X-Forwarded-For", "203.0.113.2");

        assertThat(untrusted.resolveClientIp(req1)).isEqualTo("198.51.100.20");
        assertThat(untrusted.resolveClientIp(req2)).isEqualTo("198.51.100.20");
    }

    @Test
    void enforcesBoundedBucketCapacityUnderUniqueKeyFlood() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-27T10:00:00Z"));
        AuthRateLimiter limiter = new AuthRateLimiter(testProps(false, 12), clock);

        for (int i = 0; i < 100; i++) {
            limiter.checkCsrf(requestFrom("203.0.113." + i));
        }

        assertThat(limiter.currentBucketCount()).isLessThanOrEqualTo(12);
    }

    private static MockHttpServletRequest requestFrom(String remoteAddr) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr(remoteAddr);
        return req;
    }

    private static AuthProperties testProps(boolean trustForwarded, int maxBuckets) {
        return new AuthProperties(
                false,
                trustForwarded,
                Duration.ofMinutes(30),
                Duration.ofHours(12),
                new AuthProperties.Argon2Settings(16, 32, 1, 19456, 2),
                new AuthProperties.RateLimitSettings(
                        2, Duration.ofMinutes(1),
                        5, Duration.ofMinutes(1),
                        2, Duration.ofHours(1),
                        5, Duration.ofMinutes(1),
                        maxBuckets
                )
        );
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant start) {
            this.current = new AtomicReference<>(start);
        }

        void advance(Duration delta) {
            current.updateAndGet(now -> now.plus(delta));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
