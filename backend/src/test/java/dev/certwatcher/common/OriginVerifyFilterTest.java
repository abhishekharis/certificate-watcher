package dev.certwatcher.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.certwatcher.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** CloudFront adds X-Origin-Verify; anything reaching the backend without it (direct, or via another distribution) is refused. */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.origin-verify.secret=s3cret-origin-value-123")
class OriginVerifyFilterTest extends PostgresIntegrationTest {

    private static final String HEADER = "X-Origin-Verify";

    @Autowired MockMvc mvc;

    @Test
    void requestWithoutTheHeaderIs403() throws Exception {
        mvc.perform(get("/api/domains")).andExpect(status().isForbidden());
    }

    @Test
    void requestWithTheWrongHeaderIs403() throws Exception {
        mvc.perform(get("/api/domains").header(HEADER, "wrong")).andExpect(status().isForbidden());
    }

    @Test
    void forbiddenResponseIsAProblemDetail() throws Exception {
        mvc.perform(get("/api/domains"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void correctHeaderPassesThroughToSecurity() throws Exception {
        mvc.perform(get("/api/domains").header(HEADER, "s3cret-origin-value-123")).andExpect(status().isUnauthorized());
    }

    @Test
    void loginWorksWithTheCorrectHeader() throws Exception {
        mvc.perform(post("/api/auth/login").header(HEADER, "s3cret-origin-value-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"admin@example.com\",\"password\":\"admin-password-123\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void healthEndpointNeedsNoHeader() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
