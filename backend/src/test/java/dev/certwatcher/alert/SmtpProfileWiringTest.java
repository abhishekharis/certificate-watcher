package dev.certwatcher.alert;

import static org.assertj.core.api.Assertions.assertThat;

import dev.certwatcher.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Without the aws profile (local, tests) the SMTP sender stays in use. */
class SmtpProfileWiringTest extends PostgresIntegrationTest {

    @Autowired AlertSender sender;

    @Test
    void theSmtpSenderIsTheAlertSender() {
        assertThat(sender).isInstanceOf(SmtpAlertSender.class);
    }
}
