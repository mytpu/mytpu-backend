package org.mytpu.gateway.integrations.auth;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Токен ТПУ вошедшего пользователя через общую дверь identity ({@code /internal/tpu/credentials}) и профиль
 * {@code GET /v2/auth/user} ({@code apikey} + {@code Authorization: Bearer}). Токен и сессия не логируются и
 * не попадают в сообщения ошибок.
 */
final class TpuAuthClient {
    private static final Pattern SESSION = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final String COOKIE = "__Host-mytpu_session";

    private final URI identityEndpoint;
    private final URI apiEndpoint;
    private final String serviceKey;
    private final String apiKey;
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();

    TpuAuthClient(String identityUrl, String apiKey, String serviceKey, JsonMapper json) {
        this(identityUrl == null || identityUrl.isBlank() ? null : URI.create(identityUrl).resolve("/internal/tpu/credentials"),
                URI.create("https://api.tpu.ru/v2/auth/user"), apiKey == null ? "" : apiKey,
                serviceKey == null ? "" : serviceKey, json);
    }

    TpuAuthClient(URI identityEndpoint, URI apiEndpoint, String apiKey, String serviceKey, JsonMapper json) {
        this.identityEndpoint = identityEndpoint;
        this.apiEndpoint = apiEndpoint;
        this.apiKey = apiKey;
        this.serviceKey = serviceKey;
        this.json = json;
    }

    record Profile(String userId, String lichnostId, String fullName, String email) {
        @Override
        public String toString() {
            return "Profile";
        }
    }

    Profile profile() {
        if (identityEndpoint == null || apiKey.isBlank() || serviceKey.isBlank()) {
            throw new TpuAuthClient.Failure("not_configured");
        }
        HttpServletRequest request = currentRequest();
        String session = request == null ? null : session(request);
        if (session == null) {
            throw new TpuAuthClient.Failure("session_required");
        }
        String token = accessToken(request, session);
        JsonNode user = get(apiEndpoint, token);
        String userId = id(user, "user_id");
        String lichnostId = id(user, "lichnost_id");
        String fullName = fullName(user.path("lichnost"));
        String email = text(user, "email", 254);
        return new Profile(userId, lichnostId, fullName, email);
    }

    private String accessToken(HttpServletRequest request, String session) {
        var builder = HttpRequest.newBuilder(identityEndpoint).timeout(Duration.ofSeconds(5))
                .header("X-MyTPU-Service-Key", serviceKey).header("Accept", "application/json");
        String mobile = request.getHeader("X-MyTPU-Session");
        if (mobile != null) builder.header("Authorization", "Bearer " + session);
        else builder.header("Cookie", COOKIE + "=" + session);
        JsonNode credentials = send(builder.POST(HttpRequest.BodyPublishers.noBody()).build(), "identity");
        String token = restring(credentials.path("accessToken"));
        if (token.isBlank() || token.length() > 4096 || restring(credentials.path("ownerId")).isBlank()) {
            throw new TpuAuthClient.Failure("token_unavailable");
        }
        return token;
    }

    private JsonNode get(URI endpoint, String token) {
        var builder = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
                .header("apikey", apiKey).header("Authorization", "Bearer " + token)
                .header("Accept", "application/json");
        return send(builder.GET().build(), "api");
    }

    private JsonNode send(HttpRequest request, String upstream) {
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new TpuAuthClient.Failure(response.statusCode() == 401 ? "session_expired" : "upstream_" + upstream);
            }
            JsonNode node = json.readTree(response.body());
            if (node == null || !node.isObject()) throw new TpuAuthClient.Failure("upstream_" + upstream);
            return node;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new TpuAuthClient.Failure("upstream_" + upstream);
        } catch (java.io.IOException | tools.jackson.core.JacksonException error) {
            throw new TpuAuthClient.Failure("upstream_" + upstream);
        }
    }

    private static String session(HttpServletRequest request) {
        String mobile = request.getHeader("X-MyTPU-Session");
        if (mobile != null) {
            String value = mobile.startsWith("Bearer ") ? mobile.substring(7) : mobile;
            return SESSION.matcher(value).matches() ? value : null;
        }
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (COOKIE.equals(cookie.getName()) && SESSION.matcher(cookie.getValue()).matches()) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servlet ? servlet.getRequest() : null;
    }

    private static String id(JsonNode node, String field) {
        JsonNode value = node.path(field);
        String text = value.isString() || value.isIntegralNumber() ? value.asText() : "";
        if (text.isBlank() || text.length() > 64) throw new TpuAuthClient.Failure("upstream_api");
        return text;
    }

    private static String text(JsonNode node, String field, int max) {
        JsonNode value = node.path(field);
        String text = value.isString() ? value.asText().strip() : "";
        return text.length() > max ? "" : text;
    }

    private static String fullName(JsonNode person) {
        if (!person.isObject()) return "";
        String value = String.join(" ", text(person, "familiya", 128), text(person, "imya", 128), text(person, "otchestvo", 128));
        return value.strip();
    }

    private static String restring(JsonNode node) {
        return node.isString() ? node.asText() : "";
    }

    static final class Failure extends RuntimeException {
        Failure(String reason) {
            super(reason);
        }
    }
}
