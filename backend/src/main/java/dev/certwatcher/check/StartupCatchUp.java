package dev.certwatcher.check;

import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/** After a restart, check anything not checked in the last 24 hours so a restart at 06:00 doesn't skip a day. */
@Component
@ConditionalOnProperty(name = "app.check.catch-up-enabled", havingValue = "true", matchIfMissing = true)
public class StartupCatchUp {

    private final CheckBatchRunner runner;

    public StartupCatchUp(CheckBatchRunner runner) {
        this.runner = runner;
    }

    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void catchUp() {
        runner.checkStale(Duration.ofHours(24));
    }
}
