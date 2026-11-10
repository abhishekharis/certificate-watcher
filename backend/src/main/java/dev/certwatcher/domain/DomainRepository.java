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

    Page<Domain> findByUserIdOrderByHostname(long userId, Pageable pageable);
}
