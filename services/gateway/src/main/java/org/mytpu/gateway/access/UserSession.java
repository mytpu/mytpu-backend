package org.mytpu.gateway.access;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Пользователь ТПУ по сессии в запросе: cookie {@code __Host-mytpu_session} (веб) или заголовок
 * {@code X-MyTPU-Session} (мобилка). Спрашивает identity {@code /api/auth/session}; при любой ошибке — пусто,
 * вызов идёт как раньше, без пользователя. Токен сессии не логируется и не попадает в ошибки.
 */
@Component
public class UserSession {
    private static final Logger log = LoggerFactory.getLogger(UserSession.class);
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final String COOKIE = "__Host-mytpu_session";

    private final URI endpoint;
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();

    public UserSession(@Value("${mytpu.gateway.identity-url:${GATEWAY_IDENTITY_URL:}}") String identityUrl, JsonMapper json) {
        URI base = identityUrl == null || identityUrl.isBlank() ? null : URI.create(identityUrl);
        this.endpoint = base == null || base.getHost() == null ? null : base.resolve("/api/auth/session");
        this.json = json;
    }

    /** id пользователя из сессии запроса; пусто — сессии нет, она чужая/истекла или identity недоступна. */
    public Optional<String> userId(HttpServletRequest request) {
        if (request == null || endpoint == null) return Optional.empty();
        String session = session(request);
        if (session == null) return Optional.empty();
        var builder = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(3))
                .header("Accept", "application/json");
        if (request.getHeader("X-MyTPU-Session") != null) builder.header("Authorization", "Bearer " + session);
        else builder.header("Cookie", COOKIE + "=" + session);
        try {
            var response = http.send(builder.GET().build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return Optional.empty();
            JsonNode claims = json.readTree(response.body());
            String id = claims == null ? "" : claims.path("id").asText("");
            return id.isBlank() || id.length() > 128 ? Optional.empty() : Optional.of(id);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (java.io.IOException | tools.jackson.core.JacksonException error) {
            log.warn("Проверка сессии пользователя не удалась ({})", error.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static String session(HttpServletRequest request) {
        String mobile = request.getHeader("X-MyTPU-Session");
        if (mobile != null) {
            String value = mobile.startsWith("Bearer ") ? mobile.substring(7) : mobile;
            return TOKEN.matcher(value).matches() ? value : null;
        }
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (COOKIE.equals(cookie.getName()) && TOKEN.matcher(cookie.getValue()).matches()) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }
}
