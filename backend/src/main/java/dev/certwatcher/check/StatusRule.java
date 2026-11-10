package dev.certwatcher.check;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

public final class StatusRule {

    private static final long SECONDS_PER_DAY = 86_400;

    private StatusRule() {}

    /** Whole days until expiry, rounded down; negative once the certificate has expired. */
    public static long daysRemaining(Instant notAfter, Clock clock) {
        long seconds = Duration.between(clock.instant(), notAfter).getSeconds();
        return Math.floorDiv(seconds, SECONDS_PER_DAY);
    }

    public static CheckStatus statusFor(Instant notAfter, Clock clock) {
        long days = daysRemaining(notAfter, clock);
        if (days < 0) {
            return CheckStatus.EXPIRED;
        }
        return days <= 30 ? CheckStatus.EXPIRING : CheckStatus.OK;
    }
}
