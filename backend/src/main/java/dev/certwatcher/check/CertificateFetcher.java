package dev.certwatcher.check;

import dev.certwatcher.domain.ResolvedTarget;

/** Seam around the network: reads the leaf certificate presented by a (already validated) target. */
public interface CertificateFetcher {
    CertificateInfo fetch(ResolvedTarget target) throws CertificateFetchException;
}
