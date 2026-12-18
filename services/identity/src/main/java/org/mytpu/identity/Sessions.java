package org.mytpu.identity;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Function;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

@Component
class Sessions {
    /** Сессия входа живёт неделю: приложение хранит токен между запусками, а не просит вход каждый день. */
    static final Duration LIFETIME = Duration.ofDays(7);

    private final OAuthProvider provider;
    private final Cache<String, Session> active = Caffeine.newBuilder()
            .maximumSize(10_000).expireAfterWrite(LIFETIME).build();

    Sessions(OAuthProvider provider) {
        this.provider = provider;
    }

    record Identity(OAuthProvider.Profile profile, OAuthProvider.Tokens tokens, String applicationId) {}

    record Verified(OAuthProvider.Profile profile, String applicationId) {}

    record AcademicCredentials(String ownerId, String accessToken) {
        @Override
        public String toString() {
            return "AcademicCredentials";
        }
    }

    private static final class Session {
        final Verified verified;
        final boolean mobile;
        OAuthProvider.Tokens tokens;

        Session(Identity identity, boolean mobile) {
            verified = new Verified(identity.profile(), identity.applicationId());
            tokens = identity.tokens();
            this.mobile = mobile;
        }
    }

    String open(Identity identity, boolean mobile) {
        String id = AuthSecrets.generate();
        active.put(id, new Session(identity, mobile));
        return id;
    }

    Verified verify(String id, boolean mobile) {
        return verified(id, mobile, null, session -> session.verified);
    }

    AcademicCredentials academicCredentials(String id, boolean mobile, String applicationId) {
        return verified(id, mobile, applicationId,
                session -> new AcademicCredentials(session.verified.profile().id(), session.tokens.access()));
    }

    private <T> T verified(String id, boolean mobile, String applicationId, Function<Session, T> result) {
        Session session = lookup(id, mobile);
        if (session == null) {
            return null;
        }
        synchronized (session) {
            if (lookup(id, mobile) != session
                    || (applicationId != null && !applicationId.equals(session.verified.applicationId()))) {
                return null;
            }
            if (!session.tokens.expiresAt().isAfter(Instant.now())) {
                try {
                    session.tokens = provider.refresh(session.tokens);
                } catch (OAuthProvider.Failure failure) {
                    if (!failure.rejected) {
                        throw failure;
                    }
                    active.asMap().remove(id, session);
                    return null;
                }
            }
            return lookup(id, mobile) == session ? result.apply(session) : null;
        }
    }

    void close(String id, boolean mobile) {
        Session session = lookup(id, mobile);
        if (session != null) {
            active.asMap().remove(id, session);
        }
    }

    private Session lookup(String id, boolean mobile) {
        Session session = AuthSecrets.valid(id) ? active.getIfPresent(id) : null;
        return session != null && session.mobile == mobile ? session : null;
    }
}
