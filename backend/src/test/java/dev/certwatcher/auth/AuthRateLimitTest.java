package dev.certwatcher.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.certwatcher.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@AutoConfigureMockMvc
// forwarded-hops=1 models the real deployments: exactly one trusted proxy (CloudFront or Caddy) in front of the app
@TestPropertySource(properties = {"app.auth.max-failures=5", "app.auth.forwarded-hops=1"})
class AuthRateLimitTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;

    private ResultActions login(String clientAddress, String password, String forwardedFor) throws Exception {
        var request = post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"admin@example.com\",\"password\":\"" + password + "\"}")
                .with(r -> { r.setRemoteAddr(clientAddress); return r; });
        if (forwardedFor != null) request.header("X-Forwarded-For", forwardedFor);
        return mvc.perform(request);
    }

    @Test
    void theSixthAttemptIsRefusedEvenWithTheCorrectPassword() throws Exception {
        for (int i = 0; i < 5; i++) login("10.1.0.1", "wrong", null).andExpect(status().isUnauthorized());

        login("10.1.0.1", "admin-password-123", null)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("application/problem+json")));
    }

    @Test
    void anotherClientIsNotAffected() throws Exception {
        for (int i = 0; i < 5; i++) login("10.1.0.2", "wrong", null).andExpect(status().isUnauthorized());

        login("10.1.0.3", "admin-password-123", null).andExpect(status().isOk());
    }

    @Test
    void aSuccessfulLoginResetsTheCount() throws Exception {
        for (int i = 0; i < 4; i++) login("10.1.0.4", "wrong", null).andExpect(status().isUnauthorized());
        login("10.1.0.4", "admin-password-123", null).andExpect(status().isOk());
        for (int i = 0; i < 4; i++) login("10.1.0.4", "wrong", null).andExpect(status().isUnauthorized());
    }

    @Test
    void aSpoofedFirstForwardedForEntryDoesNotSidestepTheLimit() throws Exception {
        // the proxy appends the real address (7.7.7.7) at the end; the client controls only what comes before it
        for (int i = 0; i < 5; i++) login("10.1.0.5", "wrong", "9.9.9." + i + ", 7.7.7.7").andExpect(status().isUnauthorized());

        login("10.1.0.5", "wrong", "8.8.8.8, 7.7.7.7").andExpect(status().isTooManyRequests());
    }

    @Test
    void anAttackerCannotLockSomeoneElseOutByClaimingTheirAddress() throws Exception {
        for (int i = 0; i < 5; i++) login("10.1.0.6", "wrong", "4.4.4.4, 3.3.3.3").andExpect(status().isUnauthorized());

        // a different real client (appended address 2.2.2.2) that the attacker "named" as the first entry is unaffected
        login("10.1.0.6", "admin-password-123", "3.3.3.3, 2.2.2.2").andExpect(status().isOk());
    }
}
