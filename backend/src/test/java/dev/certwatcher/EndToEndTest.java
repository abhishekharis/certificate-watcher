package dev.certwatcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.certwatcher.check.CertificateFetcher;
import dev.certwatcher.check.CertificateInfo;
import dev.certwatcher.check.DailyCheckJob;
import dev.certwatcher.domain.DomainRepository;
import dev.certwatcher.support.PostgresIntegrationTest;
import dev.certwatcher.support.StubResolverConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** Login -> add a domain -> first check runs -> dashboard shows EXPIRING -> exactly one email, even after the daily job. */
@AutoConfigureMockMvc
@Import(StubResolverConfig.class)
class EndToEndTest extends PostgresIntegrationTest {

    private static final GenericContainer<?> MAILPIT =
            new GenericContainer<>("axllent/mailpit").withExposedPorts(1025, 8025).waitingFor(Wait.forListeningPorts(1025, 8025));

    static {
        MAILPIT.start();
    }

    @DynamicPropertySource
    static void mail(DynamicPropertyRegistry registry) {
        registry.add("spring.mail.host", MAILPIT::getHost);
        registry.add("spring.mail.port", () -> MAILPIT.getMappedPort(1025));
    }

    @Autowired MockMvc mvc;
    @Autowired DomainRepository domains;
    @Autowired DailyCheckJob dailyJob;
    @MockitoBean CertificateFetcher fetcher;

    private String mailpitMessages() throws Exception {
        String url = "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + "/api/v1/messages";
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url)).build(),
                HttpResponse.BodyHandlers.ofString()).body();
    }

    @Test
    void addDomainShowsExpiringOnTheDashboardAndSendsExactlyOneEmail() throws Exception {
        domains.deleteAll();
        when(fetcher.fetch(any())).thenReturn(
                new CertificateInfo(Instant.now().plus(Duration.ofDays(5)).plus(Duration.ofHours(1)), "Test CA", "CN=e2e.example.com"));

        String loginBody = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"admin@example.com\",\"password\":\"admin-password-123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String bearer = "Bearer " + loginBody.replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");

        mvc.perform(post("/api/domains").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hostname\":\"e2e.example.com\"}"))
                .andExpect(status().isCreated());

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            String dashboard = mvc.perform(get("/api/domains").header("Authorization", bearer))
                    .andReturn().getResponse().getContentAsString();
            assertThat(dashboard).contains("\"status\":\"EXPIRING\"").contains("\"daysRemaining\":5");
        });
        await().atMost(Duration.ofSeconds(15)).untilAsserted(
                () -> assertThat(mailpitMessages()).contains("\"total\":1").contains("e2e.example.com"));

        dailyJob.run(); // checks again, finds the same certificate: no second email

        Thread.sleep(500);
        assertThat(mailpitMessages()).contains("\"total\":1");
    }
}
