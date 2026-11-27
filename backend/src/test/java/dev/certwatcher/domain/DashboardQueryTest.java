package dev.certwatcher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.certwatcher.auth.JwtService;
import dev.certwatcher.auth.User;
import dev.certwatcher.auth.UserRepository;
import dev.certwatcher.check.CheckResult;
import dev.certwatcher.check.CheckResultRepository;
import dev.certwatcher.check.CheckStatus;
import dev.certwatcher.support.PostgresIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import java.time.Duration;
import java.time.Instant;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class DashboardQueryTest extends PostgresIntegrationTest {

    @Autowired DashboardService dashboard;
    @Autowired DomainRepository domains;
    @Autowired CheckResultRepository results;
    @Autowired UserRepository users;
    @Autowired EntityManagerFactory emf;
    @Autowired JwtService jwt;
    @Autowired MockMvc mvc;

    private User admin;

    @BeforeEach
    void setUp() {
        domains.deleteAll();
        admin = users.findByEmail("admin@example.com").orElseThrow();
    }

    private Domain domain(User owner, String host) {
        return domains.save(new Domain(owner, host, 443));
    }

    private void result(Domain d, Instant checkedAt, CheckStatus status, Instant notAfter) {
        results.save(new CheckResult(d, checkedAt, status, notAfter, "Issuer", "CN=" + d.getHostname(), null));
    }

    @Test
    void listingTwentyDomainsWithHistoryNeedsAtMostTwoStatements() {
        for (int i = 0; i < 20; i++) {
            Domain d = domain(admin, String.format("h%02d.example.com", i));
            for (int j = 0; j < 3; j++) {
                result(d, Instant.now().minus(Duration.ofDays(3 - j)), CheckStatus.OK, Instant.now().plus(Duration.ofDays(90)));
            }
        }
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        var page = dashboard.list(admin.getId(), PageRequest.of(0, 20));

        assertThat(page.items()).hasSize(20);
        // one query for the page of rows + one count query. Anything more is the N+1 problem.
        assertThat(stats.getPrepareStatementCount()).isLessThanOrEqualTo(2);
    }

    @Test
    void usesTheLatestResultAndComputesDaysRemaining() {
        Domain d = domain(admin, "latest.example.com");
        result(d, Instant.now().minus(Duration.ofDays(2)), CheckStatus.OK, Instant.now().plus(Duration.ofDays(90)));
        result(d, Instant.now().minus(Duration.ofDays(1)), CheckStatus.EXPIRING, Instant.now().plus(Duration.ofDays(5)).plusSeconds(60));

        DomainView view = dashboard.list(admin.getId(), PageRequest.of(0, 10)).items().getFirst();

        assertThat(view.status()).isEqualTo("EXPIRING");
        assertThat(view.daysRemaining()).isEqualTo(5L);
        assertThat(view.issuer()).isEqualTo("Issuer");
    }

    @Test
    void aCertificateThatExpiredSinceTheLastCheckShowsAsExpiredNotOk() {
        Domain d = domain(admin, "stale.example.com");
        // checked while valid ("OK"), but its expiry date has passed since and the daily job hasn't run again
        result(d, Instant.now().minus(Duration.ofDays(5)), CheckStatus.OK, Instant.now().minus(Duration.ofDays(3)));

        DomainView view = dashboard.list(admin.getId(), PageRequest.of(0, 10)).items().getFirst();

        assertThat(view.status()).isEqualTo("EXPIRED");
        assertThat(view.daysRemaining()).isNegative();
    }

    @Test
    void anUnreachableDomainCarriesTheReasonAndOthersDoNot() {
        Domain down = domain(admin, "down.example.com");
        results.save(new CheckResult(down, Instant.now(), CheckStatus.UNREACHABLE, null, null, null, "Connection refused"));
        Domain fine = domain(admin, "fine.example.com");
        result(fine, Instant.now(), CheckStatus.OK, Instant.now().plus(Duration.ofDays(90)));

        var items = dashboard.list(admin.getId(), PageRequest.of(0, 10)).items();

        assertThat(items).filteredOn(v -> v.hostname().equals("down.example.com"))
                .singleElement().satisfies(v -> {
                    assertThat(v.status()).isEqualTo("UNREACHABLE");
                    assertThat(v.errorMessage()).isEqualTo("Connection refused");
                });
        assertThat(items).filteredOn(v -> v.hostname().equals("fine.example.com"))
                .singleElement().satisfies(v -> assertThat(v.errorMessage()).isNull());
    }

    @Test
    void aDomainWithoutAnyResultIsPending() {
        domain(admin, "new.example.com");

        DomainView view = dashboard.list(admin.getId(), PageRequest.of(0, 10)).items().getFirst();

        assertThat(view.status()).isEqualTo("PENDING");
        assertThat(view.daysRemaining()).isNull();
    }

    @Test
    void rowsAreOrderedByHostnameAndNeverIncludeAnotherUsersDomains() {
        User other = users.findByEmail("other@example.com").orElseGet(() -> users.save(new User("other@example.com", "x")));
        domain(admin, "b.example.com");
        domain(admin, "a.example.com");
        domain(other, "secret.example.com");

        var items = dashboard.list(admin.getId(), PageRequest.of(0, 10)).items();

        assertThat(items).extracting(DomainView::hostname).containsExactly("a.example.com", "b.example.com");
    }

    @Test
    void getEndpointReturnsThePageForTheAuthenticatedAdmin() throws Exception {
        Domain d = domain(admin, "api.example.com");
        result(d, Instant.now(), CheckStatus.OK, Instant.now().plus(Duration.ofDays(90)));

        mvc.perform(get("/api/domains?page=0&size=10").header("Authorization", "Bearer " + jwt.issue(admin).token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].hostname").value("api.example.com"))
                .andExpect(jsonPath("$.items[0].status").value("OK"));
    }
}
