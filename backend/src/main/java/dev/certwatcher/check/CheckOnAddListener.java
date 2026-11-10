package dev.certwatcher.check;

import dev.certwatcher.domain.DomainAddedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** First check right after a domain is added, so the dashboard doesn't wait for the daily run. */
@Component
public class CheckOnAddListener {

    private static final Logger log = LoggerFactory.getLogger(CheckOnAddListener.class);

    private final CheckService checkService;

    public CheckOnAddListener(CheckService checkService) {
        this.checkService = checkService;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDomainAdded(DomainAddedEvent event) {
        try {
            checkService.check(event.domainId());
        } catch (RuntimeException e) {
            log.error("First check of domain {} failed", event.domainId(), e);
        }
    }
}
