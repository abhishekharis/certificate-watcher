package dev.certwatcher.domain;

import java.time.Instant;

/** Dashboard row. {@code status} is a CheckStatus name or "PENDING" when no check has run yet. */
public record DomainView(long id, String hostname, int port, String status, Long daysRemaining,
                         Instant notAfter, String issuer, Instant checkedAt, String errorMessage) {

    public static DomainView pending(Domain domain) {
        return new DomainView(domain.getId(), domain.getHostname(), domain.getPort(), "PENDING", null, null, null, null, null);
    }
}
