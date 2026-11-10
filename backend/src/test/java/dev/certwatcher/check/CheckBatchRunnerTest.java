package dev.certwatcher.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import dev.certwatcher.auth.User;
import dev.certwatcher.auth.UserRepository;
import dev.certwatcher.domain.Domain;
import dev.certwatcher.domain.DomainRepository;
import dev.certwatcher.support.PostgresIntegrationTest;
import dev.certwatcher.support.StubResolverConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@Import(StubResolverConfig.class)
class CheckBatchRunnerTest extends PostgresIntegrationTest {

    @Autowired CheckBatchRunner runner;
    @Autowired DomainRepository domains;
    @Autowired UserRepository users;
    @Autowired CheckResultRepository results;
    @MockitoBean CertificateFetcher fetcher;
    @MockitoSpyBean CheckService checkService;

    private User admin;

    @BeforeEach
    void setUp() throws Exception {
        domains.deleteAll();
        admin = users.findByEmail("admin@example.com").orElseThrow();
    }

    private Domain domain(String host) {
        return domains.save(new Domain(admin, host, 443));
    }

    private CertificateInfo info() {
        return new CertificateInfo(Instant.now().plus(Duration.ofDays(60)), "CA", "CN=x");
    }

    @Test
    void checksAllDomainsWithAtMostTenAtOnce() throws Exception {
        List<Domain> all = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            all.add(domain("h" + i + ".example.com"));
        }
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        when(fetcher.fetch(any())).thenAnswer(inv -> {
            maxActive.accumulateAndGet(active.incrementAndGet(), Math::max);
            Thread.sleep(50);
            active.decrementAndGet();
            return info();
        });

        runner.checkAll();

        assertThat(maxActive.get()).isLessThanOrEqualTo(10).isGreaterThan(1);
        assertThat(all).allSatisfy(d -> assertThat(results.countByDomainId(d.getId())).isEqualTo(1));
    }

    @Test
    void aFailingDomainDoesNotStopTheOthers() throws Exception {
        Domain bad = domain("bad.example.com");
        List<Domain> good = List.of(domain("g1.example.com"), domain("g2.example.com"), domain("g3.example.com"));
        when(fetcher.fetch(any())).thenReturn(info());
        doThrow(new IllegalStateException("db down")).when(checkService).check(bad.getId());

        runner.checkAll();

        assertThat(good).allSatisfy(d -> assertThat(results.countByDomainId(d.getId())).isEqualTo(1));
        assertThat(results.countByDomainId(bad.getId())).isZero();
    }

    @Test
    void checkStaleOnlyChecksDomainsWithoutARecentResult() throws Exception {
        Domain fresh = domain("fresh.example.com");
        Domain old = domain("old.example.com");
        Domain never = domain("never.example.com");
        results.save(new CheckResult(fresh, Instant.now().minus(Duration.ofHours(1)), CheckStatus.OK, Instant.now().plus(Duration.ofDays(90)), "CA", "CN=x", null));
        results.save(new CheckResult(old, Instant.now().minus(Duration.ofHours(30)), CheckStatus.OK, Instant.now().plus(Duration.ofDays(90)), "CA", "CN=x", null));
        when(fetcher.fetch(any())).thenReturn(info());

        runner.checkStale(Duration.ofHours(24));

        assertThat(results.countByDomainId(fresh.getId())).isEqualTo(1);
        assertThat(results.countByDomainId(old.getId())).isEqualTo(2);
        assertThat(results.countByDomainId(never.getId())).isEqualTo(1);
    }
}
