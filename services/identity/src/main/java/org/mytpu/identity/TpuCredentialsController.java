package org.mytpu.identity;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Общая дверь шлюза к токену ТПУ вошедшего пользователя: не только учебные данные (решение — DECISIONS.md, 14.12.2026). */
@RestController
@Profile("!mock")
@ConditionalOnProperty(name = "identity.tpu-credentials-enabled", havingValue = "true")
class TpuCredentialsController {
    static final String KEY_HEADER = "X-MyTPU-Service-Key";

    private final Sessions sessions;
    private final String serviceKey;

    TpuCredentialsController(Sessions sessions, @Value("${tpu_credentials_key:}") String serviceKey) {
        if (!AuthSecrets.valid(serviceKey)) {
            throw new IllegalStateException("Для обмена с шлюзом нужен ключ tpu_credentials_key");
        }
        this.sessions = sessions;
        this.serviceKey = serviceKey;
    }

    @PostMapping("/internal/tpu/credentials")
    ResponseEntity<Sessions.AcademicCredentials> credentials(HttpServletRequest request,
            @RequestHeader(name = KEY_HEADER, required = false) String callerKey,
            @CookieValue(name = AuthController.SESSION, required = false) String cookie,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (!request.isSecure() || !AuthSecrets.matches(serviceKey, callerKey)) {
            return error(HttpStatus.FORBIDDEN);
        }
        try {
            boolean mobile = authorization != null;
            String id = mobile ? AuthController.bearer(authorization) : cookie;
            var credentials = sessions.academicCredentials(id, mobile, null);
            return credentials == null ? error(HttpStatus.UNAUTHORIZED)
                    : ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(credentials);
        } catch (OAuthProvider.Failure failure) {
            return error(HttpStatus.BAD_GATEWAY);
        }
    }

    private static ResponseEntity<Sessions.AcademicCredentials> error(HttpStatus status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
    }
}
