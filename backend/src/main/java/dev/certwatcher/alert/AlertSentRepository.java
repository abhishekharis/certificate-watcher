package dev.certwatcher.alert;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AlertSentRepository extends JpaRepository<AlertSent, Long> {

    // Explicit query: the derived name "...CertNotAfter..." is misparsed because "After" is a Spring Data keyword.
    @Query("select count(a) > 0 from AlertSent a where a.domain.id = :domainId "
            + "and a.certNotAfter = :certNotAfter and a.thresholdDays = :thresholdDays")
    boolean existsByDomainIdAndCertNotAfterAndThresholdDays(@Param("domainId") long domainId,
                                                            @Param("certNotAfter") Instant certNotAfter,
                                                            @Param("thresholdDays") int thresholdDays);
}
