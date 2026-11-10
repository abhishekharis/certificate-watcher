package dev.certwatcher.domain;

import java.net.InetAddress;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * SSRF guard. Accepts only public DNS names on allowlisted ports, and returns the resolved address so the caller
 * connects to exactly the address that was checked (closing the DNS-rebinding gap between "check" and "connect").
 */
@Component
public class TargetValidator {

    private static final Pattern LABEL = Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?");
    private static final int DEFAULT_PORT = 443;

    private final Function<String, InetAddress[]> resolver;
    private final List<Integer> allowedPorts;

    public TargetValidator(Function<String, InetAddress[]> resolver,
                           @Value("${app.domain.allowed-ports:443}") List<Integer> allowedPorts) {
        this.resolver = resolver;
        this.allowedPorts = allowedPorts;
    }

    public ResolvedTarget validate(String hostname, Integer port) {
        String normalized = normalizeHostname(hostname);
        int effectivePort = port == null ? DEFAULT_PORT : port;
        if (!allowedPorts.contains(effectivePort)) {
            throw new InvalidTargetException("Port " + effectivePort + " is not allowed (allowed: " + allowedPorts + ")");
        }
        InetAddress[] answers;
        try {
            answers = resolver.apply(normalized);
        } catch (RuntimeException e) {
            throw new InvalidTargetException("Cannot resolve host: " + normalized);
        }
        if (answers == null || answers.length == 0) {
            throw new InvalidTargetException("Cannot resolve host: " + normalized);
        }
        for (InetAddress answer : answers) {
            if (!isPublic(answer)) {
                throw new InvalidTargetException("Host resolves to a non-public address");
            }
        }
        return new ResolvedTarget(normalized, answers[0], effectivePort);
    }

    public String normalizeHostname(String raw) {
        if (raw == null || raw.isEmpty()) {
            throw new InvalidTargetException("Hostname is required");
        }
        String host = raw.toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.isEmpty() || host.length() > 253 || !host.contains(".")) {
            throw new InvalidTargetException("Invalid hostname");
        }
        String[] labels = host.split("\\.", -1);
        for (String label : labels) {
            if (label.isEmpty() || label.length() > 63 || !LABEL.matcher(label).matches()) {
                throw new InvalidTargetException("Invalid hostname");
            }
        }
        // A numeric last label means an IPv4 literal (no real TLD is all digits): only DNS names are accepted.
        if (labels[labels.length - 1].chars().allMatch(Character::isDigit)) {
            throw new InvalidTargetException("IP addresses are not accepted; use a DNS name");
        }
        return host;
    }

    static boolean isPublic(InetAddress a) {
        // InetAddress already unwraps IPv4-mapped IPv6 (::ffff:a.b.c.d) into an Inet4Address.
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return false;
        }
        byte[] b = a.getAddress();
        if (b.length == 4) {
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            return !(b0 == 0                                  // 0.0.0.0/8 "this network"
                    || (b0 == 100 && (b1 & 0xC0) == 64)       // 100.64.0.0/10 carrier-grade NAT
                    || (b0 == 198 && (b1 & 0xFE) == 18)       // 198.18.0.0/15 benchmarking
                    || b0 >= 240);                            // 240.0.0.0/4 reserved
        }
        return (b[0] & 0xFE) != 0xFC;                         // fc00::/7 unique-local
    }
}
