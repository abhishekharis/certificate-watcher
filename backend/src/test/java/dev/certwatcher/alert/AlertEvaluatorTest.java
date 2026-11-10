package dev.certwatcher.alert;

import static org.assertj.core.api.Assertions.assertThat;

import dev.certwatcher.auth.UserRepository;
import dev.certwatcher.check.CheckResult;
import dev.certwatcher.check.CheckStatus;
import dev.certwatcher.domain.Domain;
import dev.certwatcher.domain.DomainRepository;
import dev.certwatcher.support.PostgresIntegrationTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

class AlertEvaluatorTest extends PostgresIntegrationTest {

    @Autowired DomainRepository domains;
    @Autowired UserRepository users;
    @Autowired AlertSentRepository alertsSent;
    @Autowired PlatformTransactionManager txManager;

    /** Records messages; can be told to fail, like an SMTP server that is down. */
    static class RecordingSender implements AlertSender {
        final List<AlertMessage> sent = new ArrayList<>();
        boolean failing;

        @Override
        public void send(AlertMessage message) throws AlertSendException {
            if (failing) {
                throw new AlertSendException("smtp down", null);
            }
            sent.add(message);
        }
    }

    private final Instant notAfter = Instant.parse("2027-03-01T12:00:00Z");
    private final RecordingSender sender = new RecordingSender();
    private Domain domain;

    @BeforeEach
    void setUp() {
        domains.deleteAll();
        domain = domains.save(new Domain(users.findByEmail("admin@example.com").orElseThrow(), "alerts.example.com", 443));
        sender.sent.clear();
        sender.failing = false;
    }

    private void evaluateAt(Instant now, CheckStatus status, Instant certNotAfter) {
        AlertEvaluator evaluator = new AlertEvaluator(domains, alertsSent, sender, Clock.fixed(now, ZoneOffset.UTC), txManager);
        evaluator.evaluate(domain.getId(), new CheckResult(domain, now, status, certNotAfter, "CA", "CN=x", null));
    }

    private void evaluateDaysBefore(long days, Instant certNotAfter) {
        evaluateAt(certNotAfter.minus(Duration.ofDays(days)).minusSeconds(60), CheckStatus.EXPIRING, certNotAfter);
    }

    private long rows() {
        return alertsSent.findAll().stream().filter(a -> a.getCertNotAfter().equals(notAfter)).count();
    }

    @Test
    void thirtyOneDaysBeforeExpiryNothingIsSent() {
        evaluateDaysBefore(31, notAfter);
        assertThat(sender.sent).isEmpty();
    }

    @Test
    void atThirtyFourteenAndSevenDaysOneEmailEachWithItsThreshold() {
        evaluateDaysBefore(30, notAfter);
        evaluateDaysBefore(14, notAfter);
        evaluateDaysBefore(7, notAfter);

        assertThat(sender.sent).extracting(AlertMessage::thresholdDays).containsExactly(30, 14, 7);
        assertThat(sender.sent.getFirst().to()).isEqualTo("admin@example.com");
        assertThat(sender.sent.getFirst().hostname()).isEqualTo("alerts.example.com");
        assertThat(sender.sent.getFirst().daysRemaining()).isEqualTo(30);
        assertThat(rows()).isEqualTo(3);
    }

    @Test
    void firstSeenAtFiveDaysSendsOneEmailForSevenAndRecordsAllCrossedThresholds() {
        evaluateDaysBefore(5, notAfter);

        assertThat(sender.sent).hasSize(1);
        assertThat(sender.sent.getFirst().thresholdDays()).isEqualTo(7);
        assertThat(rows()).isEqualTo(3);
    }

    @Test
    void repeatingTheSameRunSendsNothingMore() {
        evaluateDaysBefore(5, notAfter);
        evaluateDaysBefore(5, notAfter);
        evaluateDaysBefore(4, notAfter);

        assertThat(sender.sent).hasSize(1);
    }

    @Test
    void aRenewedCertificateStartsFreshAndAlertsAgain() {
        evaluateDaysBefore(5, notAfter);
        Instant renewed = notAfter.plus(Duration.ofDays(90));
        evaluateDaysBefore(29, renewed);

        assertThat(sender.sent).extracting(AlertMessage::thresholdDays).containsExactly(7, 30);
    }

    @Test
    void expiredAndUnreachableResultsSendNoEmail() {
        evaluateAt(notAfter.plus(Duration.ofDays(1)), CheckStatus.EXPIRED, notAfter);
        evaluateAt(notAfter.minus(Duration.ofDays(3)), CheckStatus.UNREACHABLE, null);

        assertThat(sender.sent).isEmpty();
        assertThat(rows()).isZero();
    }

    @Test
    void whenTheSenderFailsNothingIsRecordedAndTheNextRunRetries() {
        sender.failing = true;
        evaluateDaysBefore(10, notAfter); // must not throw

        assertThat(rows()).isZero();

        sender.failing = false;
        evaluateDaysBefore(9, notAfter);

        assertThat(sender.sent).extracting(AlertMessage::thresholdDays).containsExactly(14);
    }
}
