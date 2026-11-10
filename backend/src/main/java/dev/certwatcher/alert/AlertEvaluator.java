package dev.certwatcher.alert;

import dev.certwatcher.check.CheckResult;
import dev.certwatcher.check.CheckStatus;
import dev.certwatcher.check.StatusRule;
import dev.certwatcher.domain.Domain;
import dev.certwatcher.domain.DomainRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Decides whether a check result warrants an expiry email. Thresholds are 30, 14 and 7 days. One email per run (for
 * the most urgent crossed threshold); every crossed threshold is recorded so it is never repeated for that certificate.
 */
@Component
public class AlertEvaluator {

    static final List<Integer> THRESHOLDS = List.of(30, 14, 7);
    private static final Logger log = LoggerFactory.getLogger(AlertEvaluator.class);

    private final DomainRepository domains;
    private final AlertSentRepository alertsSent;
    private final AlertSender sender;
    private final Clock clock;
    private final TransactionTemplate tx;

    public AlertEvaluator(DomainRepository domains, AlertSentRepository alertsSent, AlertSender sender, Clock clock,
                          PlatformTransactionManager txManager) {
        this.domains = domains;
        this.alertsSent = alertsSent;
        this.sender = sender;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    /** Never throws: a failed email must not break the batch. It is retried on the next run. */
    public void evaluate(long domainId, CheckResult result) {
        try {
            if (result.getStatus() != CheckStatus.OK && result.getStatus() != CheckStatus.EXPIRING) {
                return;
            }
            Instant notAfter = result.getNotAfter();
            long days = StatusRule.daysRemaining(notAfter, clock);
            List<Integer> crossed = THRESHOLDS.stream()
                    .filter(t -> days <= t)
                    .filter(t -> !alertsSent.existsByDomainIdAndCertNotAfterAndThresholdDays(domainId, notAfter, t))
                    .toList();
            if (crossed.isEmpty()) {
                return;
            }
            Optional<Domain> domain = domains.findById(domainId);
            Optional<String> recipient = domains.findOwnerEmail(domainId);
            if (domain.isEmpty() || recipient.isEmpty()) {
                return; // domain deleted meanwhile
            }
            int mostUrgent = Collections.min(crossed);
            try {
                sender.send(new AlertMessage(recipient.get(), domain.get().getHostname(), notAfter, days, mostUrgent));
            } catch (AlertSendException e) {
                log.error("Alert for domain {} not sent; will retry on the next run", domainId, e);
                return;
            }
            record(domainId, notAfter, crossed);
        } catch (RuntimeException e) {
            log.error("Alert evaluation for domain {} failed", domainId, e);
        }
    }

    private void record(long domainId, Instant notAfter, List<Integer> crossed) {
        try {
            tx.executeWithoutResult(s -> {
                Domain ref = domains.getReferenceById(domainId);
                Instant now = clock.instant();
                crossed.forEach(t -> alertsSent.save(new AlertSent(ref, notAfter, t, now)));
            });
        } catch (DataIntegrityViolationException e) {
            log.warn("Alert rows for domain {} already recorded or domain deleted", domainId);
        }
    }
}
