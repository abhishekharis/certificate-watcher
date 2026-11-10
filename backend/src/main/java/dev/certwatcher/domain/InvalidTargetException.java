package dev.certwatcher.domain;

public class InvalidTargetException extends RuntimeException {
    public InvalidTargetException(String message) {
        super(message);
    }
}
