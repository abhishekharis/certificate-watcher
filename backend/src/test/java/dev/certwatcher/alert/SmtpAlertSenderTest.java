package dev.certwatcher.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

class SmtpAlertSenderTest {

    private static GenericContainer<?> mailpit;

    @BeforeAll
    static void start() {
        mailpit = new GenericContainer<>("axllent/mailpit").withExposedPorts(1025, 8025).waitingFor(Wait.forListeningPorts(1025, 8025));
        mailpit.start();
    }

    @AfterAll
    static void stop() {
        mailpit.stop();
    }

    private static SmtpAlertSender senderTo(String host, int port) {
        JavaMailSenderImpl mail = new JavaMailSenderImpl();
        mail.setHost(host);
        mail.setPort(port);
        return new SmtpAlertSender(mail, "certwatcher@example.com");
    }

    private final AlertMessage message =
            new AlertMessage("admin@example.com", "smtp.example.com", Instant.parse("2027-03-01T12:00:00Z"), 29, 30);

    @Test
    void deliversAnEmailMentioningTheHostnameAndThreshold() throws Exception {
        senderTo(mailpit.getHost(), mailpit.getMappedPort(1025)).send(message);

        String api = "http://" + mailpit.getHost() + ":" + mailpit.getMappedPort(8025) + "/api/v1/messages";
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            String body = HttpClient.newHttpClient()
                    .send(HttpRequest.newBuilder(URI.create(api)).build(), HttpResponse.BodyHandlers.ofString()).body();
            assertThat(body).contains("admin@example.com").contains("smtp.example.com").contains("30");
        });
    }

    @Test
    void anUnreachableSmtpServerRaisesAlertSendException() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        assertThatThrownBy(() -> senderTo("localhost", closedPort).send(message)).isInstanceOf(AlertSendException.class);
    }
}
