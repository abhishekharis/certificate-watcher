package dev.certwatcher.check;

import dev.certwatcher.alert.AlertEvaluator;
import dev.certwatcher.domain.Domain;
import dev.certwatcher.domain.DomainRepository;
import dev.certwatcher.domain.ResolvedTarget;
import dev.certwatcher.domain.TargetValidator;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CheckService {

    private static final Logger log = LoggerFactory.getLogger(CheckService.class);
    private static final int MAX_ERROR_LENGTH = 1000;
    private static final int MAX_NAME_LENGTH = 512; // width of check_results.issuer / subject

    private final DomainRepository domains;
    private final CheckResultRepository results;
    private final TargetValidator validator;
    private final CertificateFetcher fetcher;
    private final AlertEvaluator alertEvaluator;
    private final Clock clock;
    private final TransactionTemplate tx;
    /** Domains with a check currently running: a second, overlapping check is skipped (no duplicate rows or alerts). */
    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();

    public CheckService(DomainRepository domains, CheckResultRepository results, TargetValidator validator,
                        CertificateFetcher fetcher, AlertEvaluator alertEvaluator, Clock clock,
                        PlatformTransactionManager txManager) {
        this.domains = domains;
        this.results = results;
        this.validator = validator;
        this.fetcher = fetcher;
        this.alertEvaluator = alertEvaluator;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    /**
     * Checks one domain. The network call runs with no transaction open; only the final save is transactional.
     * Returns empty if the domain no longer exists (e.g. deleted while the check was in flight).
     */
    public Optional<CheckResult> check(long domainId) {
        if (!inFlight.add(domainId)) {
            log.debug("A check of domain {} is already running; skipping this one", domainId);
            return Optional.empty();
        }
        try {
            return checkNow(domainId);
        } finally {
            inFlight.remove(domainId);
        }
    }

    private Optional<CheckResult> checkNow(long domainId) {
        Optional<Domain> found = domains.findById(domainId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Domain domain = found.get();

        CheckStatus status;
        Instant notAfter = null;
        String issuer = null;
        String subject = null;
        String error = null;
        try {
            ResolvedTarget target = validator.validate(domain.getHostname(), domain.getPort());
            CertificateInfo info = fetcher.fetch(target);
            notAfter = info.notAfter();
            issuer = truncate(info.issuer(), MAX_NAME_LENGTH);
            subject = truncate(info.subject(), MAX_NAME_LENGTH);
            status = StatusRule.statusFor(notAfter, clock);
        } catch (CertificateFetchException | RuntimeException e) { // RuntimeException includes InvalidTargetException
            status = CheckStatus.UNREACHABLE;
            error = truncate(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(), MAX_ERROR_LENGTH);
        }

        CheckStatus finalStatus = status;
        Instant finalNotAfter = notAfter;
        String finalIssuer = issuer;
        String finalSubject = subject;
        String finalError = error;
        Optional<CheckResult> saved;
        try {
            saved = tx.execute(s -> {
                if (!domains.existsById(domainId)) {
                    return Optional.<CheckResult>empty();
                }
                return Optional.of(results.save(new CheckResult(domains.getReferenceById(domainId), clock.instant(),
                        finalStatus, finalNotAfter, finalIssuer, finalSubject, finalError)));
            });
        } catch (DataIntegrityViolationException e) {
            if (domains.existsById(domainId)) {
                throw e; // not the "deleted meanwhile" race: a real data problem must not be silently swallowed
            }
            log.debug("Domain {} was deleted during its check; result dropped", domainId);
            return Optional.empty();
        }
        saved.ifPresent(result -> alertEvaluator.evaluate(domainId, result));
        return saved;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
