package dev.certwatcher.domain;

import java.time.Instant;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DomainRepository extends JpaRepository<Domain, Long> {

    Optional<Domain> findByIdAndUserId(long id, long userId);

    long countByUserId(long userId);

    boolean existsByUserIdAndHostnameAndPort(long userId, String hostname, int port);

    @Query("select d.id from Domain d")
    List<Long> findAllIds();

    @Query("""
            select d.id from Domain d
            where not exists (select 1 from CheckResult r where r.domain = d and r.checkedAt > :since)
            """)
    List<Long> findIdsWithoutResultSince(@Param("since") Instant since);

    /**
     * Dashboard rows in ONE statement: each domain left-joined to its latest check result (highest id), projected
     * straight into a DTO. Replaces "load domains, then query the latest result per domain" (the N+1 problem).
     */
    @Query(value = """
            select new dev.certwatcher.domain.DomainRow(d.id, d.hostname, d.port, r.status, r.notAfter, r.issuer, r.checkedAt, r.errorMessage)
            from Domain d
            left join CheckResult r on r.domain = d
                and r.id = (select max(r2.id) from CheckResult r2 where r2.domain = d)
            where d.user.id = :userId
            order by d.hostname
            """,
            countQuery = "select count(d) from Domain d where d.user.id = :userId")
    Page<DomainRow> findDashboardRows(@Param("userId") long userId, Pageable pageable);

    @Query("select u.email from Domain d join d.user u where d.id = :domainId")
    Optional<String> findOwnerEmail(@Param("domainId") long domainId);
}
