package dev.certwatcher.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class LoginRateLimiterTest {

    /** A clock the test can move forward. */
    static class MovableClock extends Clock {
        private Instant now = Instant.parse("2026-11-27T10:00:00Z");
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private final MovableClock clock = new MovableClock();
    private final LoginRateLimiter limiter = new LoginRateLimiter(clock, 5, Duration.ofMinutes(15));

    @Test
    void fiveAttemptsAreAllowedAndTheSixthIsRefused() {
        for (int i = 0; i < 5; i++) assertThat(limiter.tryAcquire("1.1.1.1")).isTrue();
        assertThat(limiter.tryAcquire("1.1.1.1")).isFalse();
    }

    @Test
    void theBlockEndsWhenTheWindowHasPassed() {
        for (int i = 0; i < 5; i++) limiter.tryAcquire("1.1.1.1");
        clock.advance(Duration.ofMinutes(16));
        assertThat(limiter.tryAcquire("1.1.1.1")).isTrue();
    }

    @Test
    void aSuccessfulLoginClearsTheCount() {
        for (int i = 0; i < 4; i++) limiter.tryAcquire("1.1.1.1");
        limiter.recordSuccess("1.1.1.1");
        for (int i = 0; i < 5; i++) assertThat(limiter.tryAcquire("1.1.1.1")).isTrue();
    }

    @Test
    void clientsAreCountedIndependently() {
        for (int i = 0; i < 6; i++) limiter.tryAcquire("1.1.1.1");
        assertThat(limiter.tryAcquire("2.2.2.2")).isTrue();
    }

    @Test
    void retryAfterIsTheTimeLeftInTheWindowAndAtLeastOneSecond() {
        for (int i = 0; i < 5; i++) limiter.tryAcquire("1.1.1.1");
        clock.advance(Duration.ofMinutes(10));
        assertThat(limiter.retryAfter("1.1.1.1")).isBetween(Duration.ofMinutes(4), Duration.ofMinutes(5));
        assertThat(limiter.retryAfter("never-seen")).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void expiredClientsAreForgottenSoMemoryDoesNotGrowWithoutBound() {
        for (int i = 0; i < 500; i++) limiter.tryAcquire("client-" + i);
        assertThat(limiter.size()).isEqualTo(500);
        clock.advance(Duration.ofMinutes(16));
        limiter.tryAcquire("someone-new");
        assertThat(limiter.size()).isEqualTo(1);
    }

    @Test
    void aBurstOfConcurrentAttemptsCannotExceedTheLimit() throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(16);
        var allowed = new java.util.concurrent.atomic.AtomicInteger();
        var start = new java.util.concurrent.CountDownLatch(1);
        var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (int i = 0; i < 64; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                if (limiter.tryAcquire("9.9.9.9")) allowed.incrementAndGet();
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) f.get();
        pool.shutdown();
        assertThat(allowed.get()).isEqualTo(5);
    }
}
