package dev.certwatcher.domain;

public class DomainNotFoundException extends RuntimeException {
    public DomainNotFoundException(long id) {
        super("Domain not found: " + id);
    }
}
