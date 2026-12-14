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

@RestController
@Profile("!mock")
@ConditionalOnProperty(name = "identity.academic-credentials-enabled", havingValue = "true")
class AcademicCredentialsController {
    private final String applicationId;
    private final Sessions sessions;
    private final String serviceKey;

    AcademicCredentialsController(IdentitySettings settings, Sessions sessions,
                                  @Value("${academic_identity_key:}") String serviceKey) {
        if (!AuthSecrets.valid(serviceKey) || settings.applicationId().isBlank()) {
            throw new IllegalStateException("Для учебного обмена нужен ключ academic_identity_key и ID приложения");
        }
        this.applicationId = settings.applicationId();
        this.sessions = sessions;
        this.serviceKey = serviceKey;
    }

    @PostMapping("/internal/academic/credentials")
    ResponseEntity<Sessions.AcademicCredentials> credentials(HttpServletRequest request,
            @RequestHeader(name = "X-MyTPU-Academic-Key", required = false) String callerKey,
            @RequestHeader(name = "X-MyTPU-Application", required = false) String callerApplication,
            @CookieValue(name = AuthController.SESSION, required = false) String cookie,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (!request.isSecure() || !AuthSecrets.matches(serviceKey, callerKey)
                || !applicationId.equals(callerApplication)) {
            return error(HttpStatus.FORBIDDEN);
        }
        try {
            boolean mobile = authorization != null;
            String id = mobile ? AuthController.bearer(authorization) : cookie;
            var credentials = sessions.academicCredentials(id, mobile, applicationId);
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
