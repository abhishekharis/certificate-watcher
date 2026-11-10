package dev.certwatcher.domain;

public class DomainLimitExceededException extends RuntimeException {
    public DomainLimitExceededException(int max) {
        super("Domain limit reached (" + max + ")");
    }
}
