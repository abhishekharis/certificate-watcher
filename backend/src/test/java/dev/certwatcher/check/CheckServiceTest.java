package dev.certwatcher.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.certwatcher.auth.UserRepository;
import dev.certwatcher.domain.Domain;
import dev.certwatcher.domain.DomainRepository;
import dev.certwatcher.support.PostgresIntegrationTest;
import dev.certwatcher.support.StubResolverConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Import(StubResolverConfig.class)
class CheckServiceTest extends PostgresIntegrationTest {

    @Autowired CheckService service;
    @Autowired DomainRepository domains;
    @Autowired UserRepository users;
    @Autowired CheckResultRepository results;
    @MockitoBean CertificateFetcher fetcher;

    private Domain newDomain(String host) {
        return domains.save(new Domain(users.findByEmail("admin@example.com").orElseThrow(), host, 443));
    }

    private CertificateInfo certExpiringIn(Duration d) {
        return new CertificateInfo(Instant.now().plus(d), "Issuer CA", "CN=example.com");
    }

    @Test
    void successfulFetchIsStoredWithItsStatus() throws Exception {
        Domain expiring = newDomain("expiring.example.com");
        Domain healthy = newDomain("healthy.example.com");
        when(fetcher.fetch(any())).thenReturn(certExpiringIn(Duration.ofDays(20)), certExpiringIn(Duration.ofDays(60)));

        CheckResult a = service.check(expiring.getId()).orElseThrow();
        CheckResult b = service.check(healthy.getId()).orElseThrow();

        assertThat(a.getStatus()).isEqualTo(CheckStatus.EXPIRING);
        assertThat(a.getIssuer()).isEqualTo("Issuer CA");
        assertThat(a.getSubject()).isEqualTo("CN=example.com");
        assertThat(b.getStatus()).isEqualTo(CheckStatus.OK);
        assertThat(results.findById(a.getId())).isPresent();
    }

    @Test
    void fetchFailureIsStoredAsUnreachableWithTheMessage() throws Exception {
        Domain d = newDomain("down.example.com");
        when(fetcher.fetch(any())).thenThrow(new CertificateFetchException("boom", null));

        CheckResult r = service.check(d.getId()).orElseThrow();

        assertThat(r.getStatus()).isEqualTo(CheckStatus.UNREACHABLE);
        assertThat(r.getErrorMessage()).contains("boom");
        assertThat(r.getNotAfter()).isNull();
    }

    @Test
    void theNetworkCallDoesNotRunInsideATransaction() throws Exception {
        Domain d = newDomain("tx.example.com");
        when(fetcher.fetch(any())).thenAnswer(inv -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return certExpiringIn(Duration.ofDays(60));
        });

        assertThat(service.check(d.getId())).isPresent();
    }

    @Test
    void aDomainDeletedWhileTheCheckIsInFlightLeavesNoRowAndNoError() throws Exception {
        Domain d = newDomain("vanishing.example.com");
        long before = results.count();
        when(fetcher.fetch(any())).thenAnswer(inv -> {
            domains.deleteById(d.getId());
            return certExpiringIn(Duration.ofDays(60));
        });

        Optional<CheckResult> result = service.check(d.getId());

        assertThat(result).isEmpty();
        assertThat(results.count()).isEqualTo(before);
    }

    @Test
    void unknownDomainReturnsEmpty() {
        assertThat(service.check(-1L)).isEmpty();
    }

    @Test
    void aVeryLongIssuerAndSubjectAreTruncatedInsteadOfLosingTheResult() throws Exception {
        Domain d = newDomain("longdn.example.com");
        String longName = "CN=" + "x".repeat(700);
        when(fetcher.fetch(any())).thenReturn(new CertificateInfo(Instant.now().plus(Duration.ofDays(60)), longName, longName));

        Optional<CheckResult> result = service.check(d.getId());

        assertThat(result).isPresent();
        assertThat(results.findById(result.get().getId()).orElseThrow().getIssuer()).hasSize(512);
        assertThat(results.countByDomainId(d.getId())).isEqualTo(1);
    }

    @Test
    void twoOverlappingChecksOfOneDomainCallTheFetcherOnce() throws Exception {
        Domain d = newDomain("overlap.example.com");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(fetcher.fetch(any())).thenAnswer(inv -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return certExpiringIn(Duration.ofDays(60));
        });
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Optional<CheckResult>> first = pool.submit(() -> service.check(d.getId()));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

            Optional<CheckResult> second = service.check(d.getId()); // while the first is still inside the fetch
            release.countDown();

            assertThat(second).isEmpty();
            assertThat(first.get(5, TimeUnit.SECONDS)).isPresent();
            verify(fetcher, times(1)).fetch(any());
            assertThat(results.countByDomainId(d.getId())).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(service.check(d.getId())).isPresent(); // the guard is released afterwards
    }
}
