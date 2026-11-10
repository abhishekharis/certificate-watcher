package dev.certwatcher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.certwatcher.auth.JwtService;
import dev.certwatcher.auth.User;
import dev.certwatcher.auth.UserRepository;
import dev.certwatcher.support.PostgresIntegrationTest;
import dev.certwatcher.support.StubResolverConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@AutoConfigureMockMvc
@RecordApplicationEvents
@Import(StubResolverConfig.class)
class DomainControllerTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired DomainRepository domains;
    @Autowired JwtService jwt;
    @Autowired ApplicationEvents events;

    private User admin;
    private String bearer;

    @BeforeEach
    void setUp() {
        domains.deleteAll();
        admin = users.findByEmail("admin@example.com").orElseThrow();
        bearer = "Bearer " + jwt.issue(admin).token();
    }

    private MockHttpServletRequestBuilder add(String json) {
        return post("/api/domains").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    @Test
    void addingADomainReturns201PendingAndPublishesOneEvent() throws Exception {
        mvc.perform(add("{\"hostname\":\"example.com\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.hostname").value("example.com"))
                .andExpect(jsonPath("$.port").value(443))
                .andExpect(jsonPath("$.status").value("PENDING"));
        assertThat(events.stream(DomainAddedEvent.class).count()).isEqualTo(1);
    }

    @Test
    void sameHostnameInDifferentCaseIs409() throws Exception {
        mvc.perform(add("{\"hostname\":\"example.com\"}")).andExpect(status().isCreated());
        mvc.perform(add("{\"hostname\":\"Example.COM\"}")).andExpect(status().isConflict());
    }

    @Test
    void disallowedPortIs422() throws Exception {
        mvc.perform(add("{\"hostname\":\"example.com\",\"port\":22}")).andExpect(status().isUnprocessableEntity());
    }

    @Test
    void fiftyFirstDomainIs422() throws Exception {
        for (int i = 0; i < 50; i++) {
            domains.save(new Domain(admin, "host" + i + ".example.com", 443));
        }
        mvc.perform(add("{\"hostname\":\"one-too-many.example.com\"}")).andExpect(status().isUnprocessableEntity());
    }

    @Test
    void deletingOwnDomainIs204AndRemovesIt() throws Exception {
        Domain d = domains.save(new Domain(admin, "mine.example.com", 443));
        mvc.perform(delete("/api/domains/" + d.getId()).header("Authorization", bearer)).andExpect(status().isNoContent());
        assertThat(domains.findById(d.getId())).isEmpty();
    }

    @Test
    void deletingAnotherUsersDomainIs404() throws Exception {
        User other = users.findByEmail("other@example.com").orElseGet(() -> users.save(new User("other@example.com", "x")));
        Domain theirs = domains.save(new Domain(other, "theirs.example.com", 443));
        mvc.perform(delete("/api/domains/" + theirs.getId()).header("Authorization", bearer)).andExpect(status().isNotFound());
        assertThat(domains.findById(theirs.getId())).isPresent();
    }

    @Test
    void unauthenticatedIs401() throws Exception {
        mvc.perform(post("/api/domains").contentType(MediaType.APPLICATION_JSON).content("{\"hostname\":\"example.com\"}"))
                .andExpect(status().isUnauthorized());
    }
}
