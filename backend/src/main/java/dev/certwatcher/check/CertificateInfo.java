package dev.certwatcher.check;

import java.time.Instant;

public record CertificateInfo(Instant notAfter, String issuer, String subject) {
}
