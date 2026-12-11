package org.mytpu.identity;

import java.time.Duration;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.stereotype.Component;

@Component
class LoginAttempts {
    static final Duration LIFETIME = Duration.ofMinutes(5);

    private final Cache<String, Attempt> attempts;
    private final Cache<String, MobileGrant> mobileGrants = Caffeine.newBuilder()
            .maximumSize(10_000).expireAfterWrite(Duration.ofMinutes(1)).build();

    LoginAttempts() {
        this(Ticker.systemTicker());
    }

    LoginAttempts(Ticker ticker) {
        attempts = Caffeine.newBuilder().maximumSize(10_000).expireAfterWrite(LIFETIME).ticker(ticker).build();
    }

    record Started(String state, String tpuChallenge) {
        @Override
        public String toString() {
            return "Started";
        }
    }

    // The Android challenge protects the app handoff; the independent verifier stays in Identity.
    record Attempt(String browser, String mobileChallenge, String tpuVerifier) {
        boolean mobile() {
            return mobileChallenge != null;
        }

        @Override
        public String toString() {
            return "Attempt";
        }
    }

    private record MobileGrant(String challenge, Sessions.Identity identity) {}

    Started begin(String browser, String mobileChallenge) {
        String state = AuthSecrets.generate();
        String tpuVerifier = AuthSecrets.generate();
        attempts.put(state, new Attempt(browser, mobileChallenge, tpuVerifier));
        return new Started(state, AuthSecrets.challenge(tpuVerifier));
    }

    Attempt consume(String state, String browser) {
        if (!AuthSecrets.valid(state)) {
            return null;
        }
        Attempt attempt = attempts.getIfPresent(state);
        if (attempt != null && AuthSecrets.matches(attempt.browser(), browser)
                && attempts.asMap().remove(state, attempt)) {
            return attempt;
        }
        return null;
    }

    String grant(String challenge, Sessions.Identity identity) {
        String code = AuthSecrets.generate();
        mobileGrants.put(code, new MobileGrant(challenge, identity));
        return code;
    }

    Sessions.Identity exchange(String code, String verifier) {
        if (!AuthSecrets.valid(code) || !AuthSecrets.valid(verifier)) {
            return null;
        }
        MobileGrant grant = mobileGrants.getIfPresent(code);
        if (grant != null && AuthSecrets.matches(grant.challenge(), AuthSecrets.challenge(verifier))
                && mobileGrants.asMap().remove(code, grant)) {
            return grant.identity();
        }
        return null;
    }
}
