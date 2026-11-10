package dev.certwatcher.alert;

import java.time.Instant;

public record AlertMessage(String to, String hostname, Instant notAfter, long daysRemaining, int thresholdDays) {
}
