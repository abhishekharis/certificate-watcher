package dev.certwatcher.alert;

import static org.assertj.core.api.Assertions.assertThat;

import dev.certwatcher.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.services.sesv2.SesV2Client;

/** With the aws profile active, alerts go through SES (the SMTP sender must not be the one wired in). */
@ActiveProfiles("aws")
@TestPropertySource(properties = {"app.alert.from=certwatcher@example.com", "app.origin-verify.secret=test-origin-secret-123456"})
class AwsProfileWiringTest extends PostgresIntegrationTest {

    @Autowired AlertSender sender;
    @MockitoBean SesV2Client sesClient;

    @Test
    void theSesSenderIsTheAlertSender() {
        assertThat(sender).isInstanceOf(SesAlertSender.class);
    }
}
