package dev.certwatcher.auth;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Decides which address a request "comes from", for the login limiter.
 *
 * <p>With no trusted proxy ({@code app.auth.forwarded-hops=0}, the default) it is the direct peer. Behind exactly one
 * trusted proxy (CloudFront on AWS, Caddy on the free VM: {@code forwarded-hops=1}) it is the LAST entry of
 * {@code X-Forwarded-For}: that is the entry our own proxy appended. Entries before it are whatever the client sent
 * and are never trusted, so a client cannot pick its own limiter key or claim someone else's address. The standard
 * {@code Forwarded} header is never read. If the header is missing or shorter than the number of trusted hops, the
 * direct peer is used.
 */
@Component
public class ClientAddressResolver {

    private final int trustedHops;

    public ClientAddressResolver(@Value("${app.auth.forwarded-hops:0}") int trustedHops) {
        this.trustedHops = trustedHops;
    }

    public String resolve(HttpServletRequest request) {
        if (trustedHops <= 0) {
            return request.getRemoteAddr();
        }
        String header = request.getHeader("X-Forwarded-For");
        if (header == null) {
            return request.getRemoteAddr();
        }
        List<String> entries = Arrays.stream(header.split(",")).map(String::trim).filter(e -> !e.isEmpty()).toList();
        if (entries.size() < trustedHops) {
            return request.getRemoteAddr();
        }
        return entries.get(entries.size() - trustedHops);
    }
}
