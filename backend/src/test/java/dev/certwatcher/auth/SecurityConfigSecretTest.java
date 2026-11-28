package dev.certwatcher.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;

class SecurityConfigSecretTest {

    @Test
    void aTooShortJwtSecretStopsTheApplication() {
        assertThatThrownBy(() -> new SecurityConfig().jwtKey("too-short"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void aThirtyTwoByteSecretIsAccepted() {
        assertThat(new SecurityConfig().jwtKey("x".repeat(32)).getEncoded()).hasSize(32);
    }

    @Test
    void theAwsProfileContainsNoHardCodedSecrets() throws IOException {
        String yaml = new String(new ClassPathResource("application-aws.yml").getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(yaml).doesNotContain("local-dev").doesNotContain("change-me");
        List<String> sensitive = yaml.lines().filter(l -> l.matches("(?i).*(password|secret)\\s*:.*")).toList();
        assertThat(sensitive).isNotEmpty().allSatisfy(l -> assertThat(l).matches(".*:\\s*\\$\\{[A-Z0-9_]+}\\s*"));
    }

    @Test
    void theAwsProfileDefinesTheKeysTheApplicationReads() throws IOException {
        var source = new YamlPropertySourceLoader().load("aws", new ClassPathResource("application-aws.yml")).getFirst();
        var keys = ((MapPropertySource) source).getSource().keySet();

        assertThat(keys).contains("spring.datasource.url", "spring.datasource.username", "spring.datasource.password",
                "app.alert.from", "app.origin-verify.secret", "app.auth.forwarded-hops");
    }
}
