package dev.certwatcher.check;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CheckResultRepository extends JpaRepository<CheckResult, Long> {

    long countByDomainId(long domainId);

    Optional<CheckResult> findFirstByDomainIdOrderByIdDesc(long domainId);
}
