package dev.certwatcher.domain;

import dev.certwatcher.auth.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DomainService {

    private final DomainRepository domains;
    private final UserRepository users;
    private final TargetValidator validator;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final int maxPerUser;

    public DomainService(DomainRepository domains, UserRepository users, TargetValidator validator,
                         ApplicationEventPublisher events, PlatformTransactionManager txManager,
                         @Value("${app.domain.max-per-user:50}") int maxPerUser) {
        this.domains = domains;
        this.users = users;
        this.validator = validator;
        this.events = events;
        this.tx = new TransactionTemplate(txManager);
        this.maxPerUser = maxPerUser;
    }

    /** Validation (which does DNS) runs before the transaction opens, so no DB connection is held during it. */
    public DomainView add(long userId, String hostname, Integer port) {
        ResolvedTarget target = validator.validate(hostname, port);
        try {
            return tx.execute(status -> {
                if (domains.countByUserId(userId) >= maxPerUser) {
                    throw new DomainLimitExceededException(maxPerUser);
                }
                if (domains.existsByUserIdAndHostnameAndPort(userId, target.hostname(), target.port())) {
                    throw new DuplicateDomainException(target.hostname());
                }
                Domain saved = domains.saveAndFlush(new Domain(users.getReferenceById(userId), target.hostname(), target.port()));
                events.publishEvent(new DomainAddedEvent(saved.getId()));
                return DomainView.pending(saved);
            });
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateDomainException(target.hostname());
        }
    }

    @Transactional
    public void delete(long userId, long domainId) {
        Domain domain = domains.findByIdAndUserId(domainId, userId).orElseThrow(() -> new DomainNotFoundException(domainId));
        domains.delete(domain);
    }
}
