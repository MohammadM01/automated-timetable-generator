package io.github.mohammadm01.ismtimetables.identity.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.identity.infrastructure.AuthProperties;
import io.github.mohammadm01.ismtimetables.identity.infrastructure.SessionConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Deterministic verification of Phase 9 carry-forward item A: 12-hour absolute
 * session expiration using an injectable clock (zero real-time waiting).
 */
class AbsoluteSessionTimeoutFilterTest {

    private static final Instant START = Instant.parse("2026-12-27T08:00:00Z");

    @Test
    void enforcesAbsoluteTimeoutBeforeAtAndAfterExpirationEvenWhenActive() throws Exception {
        MutableClock clock = new MutableClock(START);
        AbsoluteSessionTimeoutFilter filter = new AbsoluteSessionTimeoutFilter(props(Duration.ofHours(12)), clock);

        // 1. Before expiration (11h 59m 59s): session stays valid
        MockHttpSession session = newSession(START);
        clock.set(START.plus(Duration.ofHours(12)).minusSeconds(1));
        runFilter(filter, session);
        assertThat(session.isInvalid()).isFalse();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();

        // 2. Exactly at expiration (12h 00m 00s): session invalidated & context cleared
        MockHttpSession atExpiry = newSession(START);
        clock.set(START.plus(Duration.ofHours(12)));
        runFilter(filter, atExpiry);
        assertThat(atExpiry.isInvalid()).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // 3. After expiration even after simulated recent activity (lastAccessed updated)
        MockHttpSession afterExpiry = newSession(START);
        afterExpiry.access();
        clock.set(START.plus(Duration.ofHours(12)).plus(Duration.ofMinutes(1)));
        runFilter(filter, afterExpiry);
        assertThat(afterExpiry.isInvalid()).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    private static MockHttpSession newSession(Instant createdAt) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionConfig.SESSION_CREATED_AT_ATTR, createdAt.toEpochMilli());
        return session;
    }

    private static void runFilter(AbsoluteSessionTimeoutFilter filter, MockHttpSession session) throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("user", null, java.util.List.of())
        );
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        req.setSession(session);
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, (r, s) -> { });
    }

    private static AuthProperties props(Duration absoluteTimeout) {
        return new AuthProperties(
                false,
                false,
                Duration.ofMinutes(30),
                absoluteTimeout,
                new AuthProperties.Argon2Settings(16, 32, 1, 19456, 2),
                new AuthProperties.RateLimitSettings(5, Duration.ofMinutes(1), 20, Duration.ofMinutes(1),
                        5, Duration.ofHours(1), 60, Duration.ofMinutes(1), 100)
        );
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;

        MutableClock(Instant initial) {
            this.now = new AtomicReference<>(initial);
        }

        void set(Instant instant) {
            now.set(instant);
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
            return now.get();
        }
    }
}
