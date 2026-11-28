package dev.certwatcher.domain;

import dev.certwatcher.check.CheckStatus;
import java.time.Instant;

/** One dashboard row as returned by the single projection query. Check columns are null until the first result. */
public record DomainRow(long id, String hostname, int port, CheckStatus status, Instant notAfter,
                        String issuer, Instant checkedAt, String errorMessage) {
}
