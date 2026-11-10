package dev.certwatcher.domain;

import java.net.InetAddress;

/** A validated connection target: connect to {@code address}, but send {@code hostname} as SNI. */
public record ResolvedTarget(String hostname, InetAddress address, int port) {
}
