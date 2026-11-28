package dev.certwatcher.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    // A fixed valid BCrypt hash, compared against when the email is unknown so response time doesn't reveal it.
    private static final String DUMMY_HASH = "$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5BEDEZy7q0oYJ5mYB0yQ3oYvT4T3e";

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final LoginRateLimiter limiter;
    private final ClientAddressResolver clients;

    public AuthController(UserRepository users, PasswordEncoder encoder, JwtService jwt, LoginRateLimiter limiter,
                          ClientAddressResolver clients) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
        this.limiter = limiter;
        this.clients = clients;
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        String client = clients.resolve(http);
        if (!limiter.tryAcquire(client)) { // counts this attempt before the password is checked
            throw new TooManyAttemptsException(limiter.retryAfter(client));
        }
        User user = users.findByEmail(request.email()).orElse(null);
        boolean matches = encoder.matches(request.password(), user != null ? user.getPasswordHash() : DUMMY_HASH);
        if (user == null || !matches) {
            throw new BadCredentialsException("Invalid credentials");
        }
        limiter.recordSuccess(client);
        return jwt.issue(user);
    }
}
