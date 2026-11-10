package dev.certwatcher.check;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class StatusRuleTest {

    private final Instant now = Instant.parse("2026-11-10T06:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    @Test
    void thirtyOneDaysIsOk() {
        assertThat(StatusRule.statusFor(now.plus(Duration.ofDays(31)), clock)).isEqualTo(CheckStatus.OK);
    }

    @Test
    void exactlyThirtyDaysIsExpiring() {
        assertThat(StatusRule.daysRemaining(now.plus(Duration.ofDays(30)), clock)).isEqualTo(30);
        assertThat(StatusRule.statusFor(now.plus(Duration.ofDays(30)), clock)).isEqualTo(CheckStatus.EXPIRING);
    }

    @Test
    void expiringRightNowIsStillExpiringWithZeroDays() {
        assertThat(StatusRule.daysRemaining(now, clock)).isZero();
        assertThat(StatusRule.statusFor(now, clock)).isEqualTo(CheckStatus.EXPIRING);
    }

    @Test
    void oneSecondInThePastIsExpired() {
        assertThat(StatusRule.daysRemaining(now.minusSeconds(1), clock)).isEqualTo(-1);
        assertThat(StatusRule.statusFor(now.minusSeconds(1), clock)).isEqualTo(CheckStatus.EXPIRED);
    }
}
