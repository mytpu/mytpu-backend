package org.mytpu.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class TpuCredentialsControllerTest {
    private static final String PATH = "/internal/tpu/credentials";
    private static final String SERVICE_HEADER = TpuCredentialsController.KEY_HEADER;
    private final String serviceKey = AuthSecrets.generate();
    private final OAuthProvider provider = mock(OAuthProvider.class);
    private final Sessions sessions = new Sessions(provider);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new TpuCredentialsController(sessions, serviceKey)).build();

    @Test
    void enablesTheEndpointOnlyWhenExplicitlyConfiguredOutsideTheMockProfile() {
        var context = new ApplicationContextRunner()
                .withUserConfiguration(TpuCredentialsController.class)
                .withBean(Sessions.class, () -> sessions)
                .withPropertyValues("tpu_credentials_key=" + serviceKey);

        context.run(app -> assertThat(app).doesNotHaveBean(TpuCredentialsController.class));
        context.withPropertyValues("identity.tpu-credentials-enabled=true")
                .run(app -> assertThat(app).hasSingleBean(TpuCredentialsController.class));
        context.withPropertyValues("identity.tpu-credentials-enabled=true", "spring.profiles.active=mock")
                .run(app -> assertThat(app).doesNotHaveBean(TpuCredentialsController.class));
    }

    @Test
    void issuesOnlyAccessTokenForEachVerifiedSessionAndRejectsRevokedSession() throws Exception {
        String browser = session("web-user", "web-access", false);
        String mobile = session("android-user", "android-access", true);

        mvc.perform(post(PATH).secure(true).header(SERVICE_HEADER, serviceKey)
                        .cookie(new Cookie("__Host-mytpu_session", browser)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ownerId").value("web-user"))
                .andExpect(jsonPath("$.accessToken").value("web-access"))
                .andExpect(jsonPath("$.refreshToken").doesNotExist());
        mvc.perform(post(PATH).secure(true).header(SERVICE_HEADER, serviceKey)
                        .header("Authorization", "Bearer " + mobile))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ownerId").value("android-user"))
                .andExpect(jsonPath("$.accessToken").value("android-access"));

        sessions.close(mobile, true);
        mvc.perform(post(PATH).secure(true).header(SERVICE_HEADER, serviceKey)
                        .header("Authorization", "Bearer " + mobile))
                .andExpect(status().isUnauthorized()).andExpect(content().string(""));
    }

    @Test
    void rejectsPlaintextAndUntrustedCallerBeforeRefresh() throws Exception {
        String id = session("user", "expired", true);

        mvc.perform(post(PATH).header(SERVICE_HEADER, serviceKey).header("X-Forwarded-Proto", "https")
                        .header("Authorization", "Bearer " + id))
                .andExpect(status().isForbidden()).andExpect(content().string(""));
        mvc.perform(post(PATH).secure(true).header("Authorization", "Bearer " + id))
                .andExpect(status().isForbidden());
        mvc.perform(post(PATH).secure(true).header(SERVICE_HEADER, "x".repeat(43)).header("Authorization", "Bearer " + id))
                .andExpect(status().isForbidden());
    }

    private String session(String owner, String token, boolean mobile) {
        return sessions.open(new Sessions.Identity(new OAuthProvider.Profile(owner, "", "", null),
                new OAuthProvider.Tokens(token, "refresh", Instant.now().plusSeconds(120)), "registered-app"), mobile);
    }
}
