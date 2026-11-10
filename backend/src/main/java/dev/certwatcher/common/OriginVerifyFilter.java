package dev.certwatcher.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * In AWS, CloudFront is the only intended entry point and adds a secret {@code X-Origin-Verify} header. The EC2
 * security group already admits only CloudFront IPs, but those ranges are shared by every CloudFront distribution,
 * so this header is what proves the request came through OUR distribution. Disabled when no secret is configured
 * (local development and tests). The health endpoint is exempt so the deploy script can poll it on localhost.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class OriginVerifyFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Origin-Verify";

    private final byte[] secret;

    public OriginVerifyFilter(@Value("${app.origin-verify.secret:}") String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return secret.length == 0 || path.equals("/actuator/health") || path.startsWith("/actuator/health/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String presented = request.getHeader(HEADER);
        boolean ok = presented != null
                && MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), secret); // constant-time
        if (!ok) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/problem+json");
            response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Forbidden\",\"status\":403,\"detail\":\"Forbidden\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
