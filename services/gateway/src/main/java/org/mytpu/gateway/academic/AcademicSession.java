package org.mytpu.gateway.academic;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("academic-mock")
class AcademicSession {
    private static final String COOKIE = "__Host-mytpu_session";
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "localhost", "[::1]");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final URI endpoint;
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();

    AcademicSession(@Value("${mytpu.gateway.identity-url:${GATEWAY_IDENTITY_URL:}}") String identityUrl, JsonMapper json) {
        URI base = URI.create(identityUrl);
        if (base.getHost() == null || base.getRawUserInfo() != null
                || !secureTransport(base)) {
            throw new IllegalArgumentException("Для academic-mock нужен адрес identity в GATEWAY_IDENTITY_URL");
        }
        endpoint = base.resolve("/api/auth/session");
        this.json = json;
    }

    private static boolean secureTransport(URI base) {
        return "https".equals(base.getScheme())
                || ("http".equals(base.getScheme()) && LOOPBACK.contains(base.getHost()));
    }

    String requireOwner(HttpServletRequest request) {
        return requireOwner(request, null);
    }

    String requireOwner(HttpServletRequest request, String applicationId) {
        var upstream = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json");
        sessionHeaders(request).forEach(upstream::header);

        try {
            var response = http.send(upstream.GET().build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401) {
                throw unauthorized();
            }
            if (response.statusCode() == 200) {
                var claims = json.readTree(response.body());
                if (claims == null || !claims.isObject()) {
                    throw new Failure(HttpStatus.SERVICE_UNAVAILABLE, "identity_unavailable");
                }
                if (applicationId != null && !applicationId.equals(claims.path("applicationId").asText(null))) {
                    throw new Failure(HttpStatus.FORBIDDEN, "session_application_mismatch");
                }
                var subject = claims.path("id");
                String owner = subject.isString() ? subject.asText() : "";
                if (!owner.isBlank() && owner.length() <= 128) {
                    return owner;
                }
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (IOException | tools.jackson.core.JacksonException ignored) {
            // Содержимое ответа identity и заголовки сессии не передаются в ошибку.
        }
        throw new Failure(HttpStatus.SERVICE_UNAVAILABLE, "identity_unavailable");
    }

    static Map<String, String> sessionHeaders(HttpServletRequest request) {
        String mobile = request.getHeader("X-MyTPU-Session");
        if (mobile != null && !mobile.isEmpty()) {
            String token = mobile.startsWith("Bearer ") ? mobile.substring(7) : mobile;
            return Map.of("Authorization", "Bearer " + requireToken(token));
        }
        return Map.of("Cookie", COOKIE + "=" + requireToken(cookie(request)));
    }

    private static String cookie(HttpServletRequest request) {
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (COOKIE.equals(cookie.getName())) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    private static String requireToken(String value) {
        if (value == null || !TOKEN.matcher(value).matches()) {
            throw unauthorized();
        }
        return value;
    }

    private static Failure unauthorized() {
        return new Failure(HttpStatus.UNAUTHORIZED, "session_required");
    }

    static final class Failure extends RuntimeException {
        final HttpStatus status;

        Failure(HttpStatus status, String code) {
            super(code);
            this.status = status;
        }
    }
}
