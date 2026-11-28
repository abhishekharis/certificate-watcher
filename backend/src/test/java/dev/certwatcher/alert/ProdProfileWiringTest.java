package dev.certwatcher.alert;

import static org.assertj.core.api.Assertions.assertThat;

import dev.certwatcher.support.PostgresIntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** The free-VM profile sends alerts over plain SMTP and, like the aws profile, ships no default secrets. */
@ActiveProfiles("prod")
@TestPropertySource(properties = {
        "app.alert.from=certwatcher@example.com",
        "spring.mail.host=localhost", "spring.mail.port=1", "spring.mail.username=user", "spring.mail.password=pw"})
class ProdProfileWiringTest extends PostgresIntegrationTest {

    @Autowired AlertSender sender;

    @Test
    void theSmtpSenderIsTheAlertSender() {
        assertThat(sender).isInstanceOf(SmtpAlertSender.class);
    }

    @Test
    void theProdProfileContainsNoHardCodedSecrets() throws IOException {
        String yaml = new String(new ClassPathResource("application-prod.yml").getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(yaml).doesNotContain("local-dev").doesNotContain("change-me");
        List<String> sensitive = yaml.lines().filter(l -> l.matches("(?i)\\s*(password|secret)\\s*:.*")).toList();
        assertThat(sensitive).isNotEmpty().allSatisfy(l -> assertThat(l).matches(".*:\\s*\\$\\{[A-Z0-9_]+}\\s*"));
    }

    @Test
    void oneTrustedProxyHopIsConfiguredBecauseTheAppSitsBehindCaddy() throws IOException {
        String yaml = new String(new ClassPathResource("application-prod.yml").getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(yaml).contains("forwarded-hops: 1").doesNotContain("forward-headers-strategy");
    }

    @Test
    void theProdProfileDefinesTheKeysTheApplicationReads() throws IOException {
        var source = new YamlPropertySourceLoader().load("prod", new ClassPathResource("application-prod.yml")).getFirst();
        var keys = ((MapPropertySource) source).getSource().keySet();

        assertThat(keys).contains("spring.datasource.url", "spring.datasource.password", "spring.mail.host",
                "spring.mail.password", "app.alert.from", "app.auth.forwarded-hops");
    }
}
