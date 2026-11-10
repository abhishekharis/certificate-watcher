package dev.certwatcher.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

class DailyCheckJobTest {

    @Test
    void runChecksEveryDomainOnce() {
        CheckBatchRunner runner = mock(CheckBatchRunner.class);

        new DailyCheckJob(runner).run();

        verify(runner).checkAll();
    }

    @Test
    void isScheduledDailyAtSixUtcByDefault() throws Exception {
        Scheduled scheduled = DailyCheckJob.class.getMethod("run").getAnnotation(Scheduled.class);

        assertThat(scheduled.cron()).isEqualTo("${app.check.cron:0 0 6 * * *}");
        assertThat(scheduled.zone()).isEqualTo("UTC");
    }
}
