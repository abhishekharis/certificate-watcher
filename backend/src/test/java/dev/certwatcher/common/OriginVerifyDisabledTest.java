package dev.certwatcher.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.certwatcher.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** With no secret configured (local dev, tests) the filter is off and Plan 1 behaviour is unchanged. */
@AutoConfigureMockMvc
class OriginVerifyDisabledTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;

    @Test
    void withoutASecretConfiguredNothingIsRejectedByTheFilter() throws Exception {
        mvc.perform(get("/api/domains")).andExpect(status().isUnauthorized());
    }
}
