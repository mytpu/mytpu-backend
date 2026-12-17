package org.mytpu.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.Instant;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AcademicCredentialsControllerTest {
    private static final String PATH = "/internal/academic/credentials";
    private static final String SERVICE_HEADER = "X-MyTPU-Academic-Key";
    private static final String APPLICATION_HEADER = "X-MyTPU-Application";
    private static final String APPLICATION = "cli_academic";
    private final String serviceKey = AuthSecrets.generate();
    private final OAuthProvider provider = mock(OAuthProvider.class);
    private final Sessions sessions = new Sessions(provider);
    private final IdentitySettings settings = new IdentitySettings(URI.create("https://app.example.test"),
            URI.create("https://app.example.test"), URI.create("https://app.example.test/auth/return"),
            "test", "test", APPLICATION);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new AcademicCredentialsController(settings, sessions, serviceKey)).build();

    @Test
    void enablesTheEndpointOnlyWhenExplicitlyConfiguredOutsideTheMockProfile() {
        var context = new ApplicationContextRunner()
                .withUserConfiguration(AcademicCredentialsController.class)
                .withBean(IdentitySettings.class, () -> settings)
                .withBean(Sessions.class, () -> sessions)
                .withPropertyValues("academic_identity_key=" + serviceKey);

        context.run(app -> assertThat(app).doesNotHaveBean(AcademicCredentialsController.class));
        context.withPropertyValues("identity.academic-credentials-enabled=true")
                .run(app -> assertThat(app).hasSingleBean(AcademicCredentialsController.class));
        context.withPropertyValues("identity.academic-credentials-enabled=true", "spring.profiles.active=mock")
                .run(app -> assertThat(app).doesNotHaveBean(AcademicCredentialsController.class));
    }

    @Test
    void issuesOnlyAccessTokenForEachVerifiedSessionAndRejectsRevokedSession() throws Exception {
        String browser = session("web-user", "web-access", APPLICATION, false);
        String mobile = session("android-user", "android-access", APPLICATION, true);

        mvc.perform(post(PATH).secure(true).header(SERVICE_HEADER, serviceKey).header(APPLICATION_HEADER, APPLICATION)
                        .cookie(new Cookie("__Host-mytpu_session", browser)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ownerId").value("web-user"))
                .andExpect(jsonPath("$.accessToken").value("web-access"))
                .andExpect(jsonPath("$.refreshToken").doesNotExist());
        mvc.perform(post(PATH).secure(true).header(SERVICE_HEADER, serviceKey).header(APPLICATION_HEADER, APPLICATION)
                        .header("Authorization", "Bearer " + mobile))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ownerId").value("android-user"))
                .andExpect(jsonPath("$.accessToken").value("android-access"));

        sessions.close(mobile, true);
        mvc.perform(post(PATH).secure(true).header(SERVICE_HEADER, serviceKey).header(APPLICATION_HEADER, APPLICATION)
                        .header("Authorization", "Bearer " + mobile))
                .andExpect(status().isUnauthorized()).andExpect(content().string(""));
    }

    @Test
    void rejectsPlaintextUntrustedCallerAndOtherApplicationBeforeRefresh() throws Exception {
        String id = sessions.open(new Sessions.Identity(new OAuthProvider.Profile("user", "", "", null),
                new OAuthProvider.Tokens("expired", "refresh", Instant.EPOCH), "other-app"), true);

        mvc.perform(post(PATH).header(SERVICE_HEADER, serviceKey).header(APPLICATION_HEADER, APPLICATION)
                        .header("X-Forwarded-Proto", "https")
                        .header("Authorization", "Bearer " + id))
                .andExpect(status().isForbidden()).andExpect(content().string(""));
        mvc.perform(post(PATH).secure(true).header(APPLICATION_HEADER, APPLICATION)
                        .header("Authorization", "Bearer " + id))
                .andExpect(status().isForbidden());
        mvc.perform(post(PATH).secure(true).header(SERVICE_HEADER, serviceKey).header(APPLICATION_HEADER, "other-app")
                        .header("Authorization", "Bearer " + id))
                .andExpect(status().isForbidden());
        mvc.perform(post(PATH).secure(true).header(SERVICE_HEADER, serviceKey).header(APPLICATION_HEADER, APPLICATION)
                        .header("Authorization", "Bearer " + id))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(provider);
    }

    private String session(String owner, String token, String application, boolean mobile) {
        return sessions.open(new Sessions.Identity(new OAuthProvider.Profile(owner, "", "", null),
                new OAuthProvider.Tokens(token, "refresh", Instant.now().plusSeconds(120)), application), mobile);
    }
}
