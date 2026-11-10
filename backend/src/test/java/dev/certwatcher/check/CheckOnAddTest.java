package dev.certwatcher.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.certwatcher.auth.UserRepository;
import dev.certwatcher.domain.DomainRepository;
import dev.certwatcher.domain.DomainService;
import dev.certwatcher.domain.DomainView;
import dev.certwatcher.domain.DuplicateDomainException;
import dev.certwatcher.support.PostgresIntegrationTest;
import dev.certwatcher.support.StubResolverConfig;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@Import(StubResolverConfig.class)
class CheckOnAddTest extends PostgresIntegrationTest {

    @Autowired DomainService domainService;
    @Autowired DomainRepository domains;
    @Autowired UserRepository users;
    @Autowired CheckResultRepository results;
    @MockitoBean CertificateFetcher fetcher;

    @BeforeEach
    void clean() {
        domains.deleteAll();
    }

    @Test
    void addingADomainTriggersAnAsynchronousFirstCheck() throws Exception {
        when(fetcher.fetch(any())).thenReturn(new CertificateInfo(Instant.now().plus(Duration.ofDays(60)), "CA", "CN=x"));
        long adminId = users.findByEmail("admin@example.com").orElseThrow().getId();

        DomainView added = domainService.add(adminId, "added.example.com", null);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(
                () -> assertThat(results.countByDomainId(added.id())).isEqualTo(1));
    }

    @Test
    void aRejectedAddTriggersNoCheck() throws Exception {
        when(fetcher.fetch(any())).thenReturn(new CertificateInfo(Instant.now().plus(Duration.ofDays(60)), "CA", "CN=x"));
        long adminId = users.findByEmail("admin@example.com").orElseThrow().getId();
        DomainView added = domainService.add(adminId, "dup.example.com", null);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(
                () -> assertThat(results.countByDomainId(added.id())).isEqualTo(1));

        assertThatThrownBy(() -> domainService.add(adminId, "dup.example.com", null))
                .isInstanceOf(DuplicateDomainException.class);
        Thread.sleep(500);

        verify(fetcher, times(1)).fetch(any());
    }
}
