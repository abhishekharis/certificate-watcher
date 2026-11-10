package dev.certwatcher.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DomainRepository extends JpaRepository<Domain, Long> {

    Optional<Domain> findByIdAndUserId(long id, long userId);

    long countByUserId(long userId);

    boolean existsByUserIdAndHostnameAndPort(long userId, String hostname, int port);
}
