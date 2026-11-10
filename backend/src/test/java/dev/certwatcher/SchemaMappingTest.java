package dev.certwatcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.certwatcher.alert.AlertSent;
import dev.certwatcher.alert.AlertSentRepository;
import dev.certwatcher.auth.User;
import dev.certwatcher.auth.UserRepository;
import dev.certwatcher.check.CheckResult;
import dev.certwatcher.check.CheckResultRepository;
import dev.certwatcher.check.CheckStatus;
import dev.certwatcher.domain.Domain;
import dev.certwatcher.domain.DomainRepository;
import dev.certwatcher.support.PostgresIntegrationTest;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class SchemaMappingTest extends PostgresIntegrationTest {

    @Autowired UserRepository users;
    @Autowired DomainRepository domains;
    @Autowired CheckResultRepository results;
    @Autowired AlertSentRepository alerts;
    @Autowired EntityManager em;

    private final Instant notAfter = Instant.now().plus(20, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);

    private Domain newDomain() {
        User user = users.save(new User("schema@example.com", "hash"));
        return domains.save(new Domain(user, "example.com", 443));
    }

    @Test
    void persistsAndReadsBackTheWholeChain() {
        Domain domain = newDomain();
        CheckResult savedResult = results.save(new CheckResult(domain, Instant.now(), CheckStatus.EXPIRING, notAfter, "Issuer CA", "CN=example.com", null));
        AlertSent savedAlert = alerts.save(new AlertSent(domain, notAfter, 30, Instant.now()));
        em.flush();
        em.clear();

        CheckResult loaded = results.findById(savedResult.getId()).orElseThrow();
        assertThat(loaded.getStatus()).isEqualTo(CheckStatus.EXPIRING);
        assertThat(loaded.getNotAfter()).isEqualTo(notAfter);
        assertThat(loaded.getIssuer()).isEqualTo("Issuer CA");
        assertThat(alerts.findById(savedAlert.getId())).isPresent();
        assertThat(domains.findById(domain.getId()).orElseThrow().getHostname()).isEqualTo("example.com");
    }

    @Test
    void rejectsDuplicateAlertForSameDomainCertificateAndThreshold() {
        Domain domain = newDomain();
        alerts.saveAndFlush(new AlertSent(domain, notAfter, 30, Instant.now()));

        assertThatThrownBy(() -> alerts.saveAndFlush(new AlertSent(domain, notAfter, 30, Instant.now())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void deletingADomainCascadesInTheDatabase() {
        Domain domain = newDomain();
        CheckResult result = results.save(new CheckResult(domain, Instant.now(), CheckStatus.OK, notAfter, "CA", "CN=example.com", null));
        AlertSent alert = alerts.save(new AlertSent(domain, notAfter, 30, Instant.now()));
        em.flush();
        em.clear(); // no managed children may reference the domain when it is removed

        domains.deleteById(domain.getId());
        em.flush();
        em.clear();

        assertThat(results.findById(result.getId())).isEmpty();
        assertThat(alerts.findById(alert.getId())).isEmpty();
    }
}
