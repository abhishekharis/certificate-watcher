package dev.certwatcher.domain;

public class DuplicateDomainException extends RuntimeException {
    public DuplicateDomainException(String hostname) {
        super("Domain already monitored: " + hostname);
    }
}
