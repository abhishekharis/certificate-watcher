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
 * Blocks a client after too many failed logins within a time window (default 5 in 15 minutes). In memory, which is
 * right for the single-instance deployment. Clients are identified by the request's remote address: under the aws/prod
 * profiles the framework resolves it from X-Forwarded-For, which is trustworthy there because the backend only accepts
 * traffic through CloudFront/Caddy. Expired entries are swept on every failure, so memory stays bounded.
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

    public synchronized boolean isBlocked(String clientKey) {
        Deque<Instant> recent = failures.get(clientKey);
        if (recent == null) {
            return false;
        }
        expire(recent);
        return recent.size() >= maxFailures;
    }

    public synchronized void recordFailure(String clientKey) {
        sweep();
        failures.computeIfAbsent(clientKey, k -> new ArrayDeque<>()).addLast(clock.instant());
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
