package org.mytpu.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class SessionsTest {
    private static final OAuthProvider.Profile PROFILE = new OAuthProvider.Profile("42", "Студент", "", null);
    private final OAuthProvider provider = mock(OAuthProvider.class);
    private final Sessions sessions = new Sessions(provider);
    private final OAuthProvider.Tokens expired = new OAuthProvider.Tokens("access", "refresh", Instant.EPOCH);

    @Test
    void refreshesExpiredTokenAndUsesRefreshedSessionUntilLogout() {
        when(provider.refresh(expired)).thenReturn(new OAuthProvider.Tokens("new", "next", Instant.now().plusSeconds(60)));
        String id = sessions.open(new Sessions.Identity(PROFILE, expired, "cli_demo"), false);

        assertThat(sessions.verify(id, false)).isEqualTo(new Sessions.Verified(PROFILE, "cli_demo"));
        assertThat(sessions.verify(id, false)).isEqualTo(new Sessions.Verified(PROFILE, "cli_demo"));
        verify(provider).refresh(expired);
        sessions.close(id, false);
        assertThat(sessions.verify(id, false)).isNull();
    }

    @Test
    void concurrentRequestsShareRefreshAndKeepApplicationBinding() throws Exception {
        when(provider.refresh(expired)).thenReturn(new OAuthProvider.Tokens("new", "next", Instant.now().plusSeconds(60)));
        String id = sessions.open(new Sessions.Identity(PROFILE, expired, "cli_demo"), false);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(() -> sessions.verify(id, false));
            var second = workers.submit(() -> sessions.verify(id, false));
            assertThat(first.get(3, TimeUnit.SECONDS)).isEqualTo(new Sessions.Verified(PROFILE, "cli_demo"));
            assertThat(second.get(3, TimeUnit.SECONDS)).isEqualTo(new Sessions.Verified(PROFILE, "cli_demo"));
        }
        verify(provider).refresh(expired);
        assertThat(sessions.verify(id, true)).isNull();
    }

    @Test
    void temporaryRefreshFailureAllowsRetryButRejectedTokenRevokesSession() {
        when(provider.refresh(expired))
                .thenThrow(new OAuthProvider.Failure(false), new OAuthProvider.Failure(true));
        String id = sessions.open(new Sessions.Identity(PROFILE, expired, "cli_demo"), false);
        assertThatThrownBy(() -> sessions.verify(id, false)).isInstanceOf(OAuthProvider.Failure.class);
        assertThat(sessions.verify(id, false)).isNull();
        assertThat(sessions.verify(id, false)).isNull();
    }
}
