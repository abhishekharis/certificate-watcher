package dev.certwatcher.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** The packaged application must not carry working default credentials. Dev credentials live in docker-compose only. */
class NoDevSecretsInJarTest {

    @Test
    void thereIsNoLocalProfileFileOnTheClasspath() {
        assertThat(new ClassPathResource("application-local.yml").exists()).isFalse();
    }

    @Test
    void noMainResourceContainsAKnownDevSecret() throws IOException {
        List<String> forbidden = List.of("change-me-local", "local-dev-secret");
        try (Stream<Path> files = Files.walk(Path.of("target/classes"))) {
            List<Path> offenders = files.filter(Files::isRegularFile).filter(p -> {
                try {
                    String text = Files.readString(p, StandardCharsets.ISO_8859_1);
                    return forbidden.stream().anyMatch(text::contains);
                } catch (IOException e) {
                    return false;
                }
            }).toList();
            assertThat(offenders).isEmpty();
        }
    }
}
