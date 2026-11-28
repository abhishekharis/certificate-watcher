package dev.certwatcher.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Allows a client a limited number of login attempts within a time window (default 5 in 15 minutes). In memory, which is
 * right for the single-instance deployment. Clients are identified by {@link ClientAddressResolver}. Expired entries are
 * swept on every attempt, so memory stays bounded.
 */
@Component
public class LoginRateLimiter {

    private final Clock clock;
    private final int maxFailures;
    private final Duration window;
    private final Map<String, Deque<Instant>> failures = new HashMap<>();

    public LoginRateLimiter(Clock clock,
                            @Value("${app.auth.max-failures:5}") int maxFailures,
                            @Value("${app.auth.window:PT15M}") Duration window) {
        this.clock = clock;
        this.maxFailures = maxFailures;
        this.window = window;
    }

    /**
     * Counts this login attempt and says whether it may proceed. Atomic: a burst of concurrent attempts cannot exceed
     * the limit, because each one is counted before its password is checked. A successful login clears the count.
     */
    public synchronized boolean tryAcquire(String clientKey) {
        sweep();
        Deque<Instant> recent = failures.computeIfAbsent(clientKey, k -> new ArrayDeque<>());
        if (recent.size() >= maxFailures) {
            return false;
        }
        recent.addLast(clock.instant());
        return true;
    }

    public synchronized void recordSuccess(String clientKey) {
        failures.remove(clientKey);
    }

    /** How long until the oldest counted failure leaves the window; at least one second. */
    public synchronized Duration retryAfter(String clientKey) {
        Deque<Instant> recent = failures.get(clientKey);
        if (recent == null || recent.isEmpty()) {
            return Duration.ofSeconds(1);
        }
        Duration left = Duration.between(clock.instant(), recent.peekFirst().plus(window));
        return left.compareTo(Duration.ofSeconds(1)) < 0 ? Duration.ofSeconds(1) : left;
    }

    synchronized int size() {
        return failures.size();
    }

    private void expire(Deque<Instant> recent) {
        Instant cutoff = clock.instant().minus(window);
        while (!recent.isEmpty() && !recent.peekFirst().isAfter(cutoff)) {
            recent.removeFirst();
        }
    }

    private void sweep() {
        failures.values().forEach(this::expire);
        failures.values().removeIf(Deque::isEmpty);
    }
}
