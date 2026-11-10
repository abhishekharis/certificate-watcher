package dev.certwatcher.check;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CheckResultRepository extends JpaRepository<CheckResult, Long> {

    long countByDomainId(long domainId);

}
