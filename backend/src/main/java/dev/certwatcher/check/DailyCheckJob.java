package dev.certwatcher.check;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Checks every monitored domain once a day (06:00 UTC by default; override with app.check.cron). */
@Component
public class DailyCheckJob {

    private final CheckBatchRunner runner;

    public DailyCheckJob(CheckBatchRunner runner) {
        this.runner = runner;
    }

    @Scheduled(cron = "${app.check.cron:0 0 6 * * *}", zone = "UTC")
    public void run() {
        runner.checkAll();
    }
}
