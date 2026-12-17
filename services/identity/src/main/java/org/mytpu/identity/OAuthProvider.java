package org.mytpu.identity;

import java.net.URI;
import java.time.Instant;

interface OAuthProvider {
    URI authorize(String state, String tpuChallenge);

    Tokens exchange(String code, String state, String tpuVerifier);

    Profile profile(Tokens tokens);

    Tokens refresh(Tokens tokens);

    URI logout(URI redirect);

    /** photo — готовая ссылка на фото из профиля ТПУ; null, если провайдер её не дал. */
    record Profile(String id, String name, String email, String photo) {}

    record Tokens(String access, String refresh, Instant expiresAt) {
        @Override
        public String toString() {
            return "Tokens";
        }
    }

    final class Failure extends RuntimeException {
        final boolean rejected;

        Failure(boolean rejected) {
            this.rejected = rejected;
        }
    }
}
