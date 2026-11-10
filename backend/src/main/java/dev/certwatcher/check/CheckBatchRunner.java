package dev.certwatcher.check;

import dev.certwatcher.domain.DomainRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Runs checks for many domains concurrently on virtual threads, with a cap on simultaneous checks. */
@Component
public class CheckBatchRunner {

    private static final Logger log = LoggerFactory.getLogger(CheckBatchRunner.class);

    private final DomainRepository domains;
    private final CheckService checkService;
    private final Clock clock;
    private final int maxConcurrency;

    public CheckBatchRunner(DomainRepository domains, CheckService checkService, Clock clock,
                            @Value("${app.check.max-concurrency:10}") int maxConcurrency) {
        this.domains = domains;
        this.checkService = checkService;
        this.clock = clock;
        this.maxConcurrency = maxConcurrency;
    }

    public void checkAll() {
        run(domains.findAllIds());
    }

    /** Checks only domains that have no result newer than {@code maxAge}. */
    public void checkStale(Duration maxAge) {
        run(domains.findIdsWithoutResultSince(clock.instant().minus(maxAge)));
    }

    private void run(List<Long> ids) {
        log.info("Checking {} domain(s)", ids.size());
        Semaphore permits = new Semaphore(maxConcurrency);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (long id : ids) {
                executor.submit(() -> {
                    permits.acquireUninterruptibly();
                    try {
                        checkService.check(id);
                    } catch (RuntimeException e) {
                        log.error("Check of domain {} failed", id, e);
                    } finally {
                        permits.release();
                    }
                });
            }
        } // close() waits for every submitted check to finish
    }
}
