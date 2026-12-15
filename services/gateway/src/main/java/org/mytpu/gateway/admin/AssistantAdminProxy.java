package org.mytpu.gateway.admin;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import org.mytpu.gateway.access.ApiClient;
import org.mytpu.gateway.access.McpKeyFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UrlPathHelper;

/**
 * Консоль ассистента через шлюз: {@code /admin/api/assistant/**} → assistant {@code /admin/**} со своим ключом
 * {@code assistant_admin_key} — assistant остаётся во внутренней сети. Роль (смотреть / менять) уже проверил доступ
 * шлюза. К текстам вопросов в журнал действий попадает только статус ответа, без тела.
 */
@RestController
public class AssistantAdminProxy {
    private static final Logger log = LoggerFactory.getLogger(AssistantAdminProxy.class);
    private static final UrlPathHelper PATHS = new UrlPathHelper();
    private static final String PREFIX = "/admin/api/assistant";
    private static final long MAX_BODY = 1024 * 1024;
    private static final int MAX_RESPONSE = 16 * 1024 * 1024;
    private static final int MAX_QUERY = 4096;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).proxy(HttpClient.Builder.NO_PROXY).build();
    private final String assistantUrl;
    private final String adminKey;
    private final AdminAuditLog audit;

    public AssistantAdminProxy(@Value("${mytpu.gateway.assistant.url}") String assistantUrl,
                               @Value("${assistant_admin_key:}") String adminKey, AdminAuditLog audit) {
        this.assistantUrl = assistantUrl.endsWith("/") ? assistantUrl.substring(0, assistantUrl.length() - 1) : assistantUrl;
        this.adminKey = adminKey.trim();
        this.audit = audit;
    }

    @RequestMapping(PREFIX + "/**")
    public ResponseEntity<byte[]> proxy(HttpServletRequest request) {
        String rest = PATHS.getPathWithinApplication(request).substring(PREFIX.length());
        if (!rest.matches("(/[A-Za-z0-9._-]+)*") || rest.contains("..")) {
            throw AdminException.notFound("assistant_path");
        }
        long length = request.getContentLengthLong();
        if (length > MAX_BODY) {
            throw new AdminException(HttpStatus.CONTENT_TOO_LARGE, "assistant_body_too_large", MAX_BODY / 1024);
        }
        HttpRequest.BodyPublisher body = body(request);
        String query = request.getQueryString();
        HttpRequest.Builder builder = HttpRequest.newBuilder(target(rest, query))
                .timeout(Duration.ofSeconds(30))
                .method(request.getMethod(), body);
        if (request.getContentType() != null) {
            builder.header("Content-Type", request.getContentType());
        }
        return send(builder, request, rest);
    }

    private static HttpRequest.BodyPublisher body(HttpServletRequest request) {
        String method = request.getMethod();
        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)) {
            return HttpRequest.BodyPublishers.noBody();
        }
        try (InputStream in = request.getInputStream()) {
            byte[] bytes = in.readNBytes((int) MAX_BODY + 1);
            if (bytes.length > MAX_BODY) {
                throw new AdminException(HttpStatus.CONTENT_TOO_LARGE, "assistant_body_too_large", MAX_BODY / 1024);
            }
            return HttpRequest.BodyPublishers.ofByteArray(bytes);
        } catch (IOException e) {
            throw AdminException.badRequest("assistant_body_unreadable");
        }
    }

    private URI target(String rest, String query) {
        if (query != null && (query.length() > MAX_QUERY || query.indexOf('#') >= 0)) {
            throw AdminException.badRequest("assistant_query_invalid", MAX_QUERY);
        }
        try {
            return URI.create(assistantUrl + "/admin" + rest
                    + (query == null || query.isEmpty() ? "" : "?" + query));
        } catch (IllegalArgumentException e) {
            throw AdminException.badRequest("assistant_query_invalid", MAX_QUERY);
        }
    }

    private ResponseEntity<byte[]> send(HttpRequest.Builder builder, HttpServletRequest request, String rest) {
        ApiClient actor = McpKeyFilter.caller(request);
        if (adminKey.isEmpty()) {
            throw new AdminException(HttpStatus.SERVICE_UNAVAILABLE, "assistant_key_missing");
        }
        builder.header("X-Internal-Key", adminKey).header("X-Admin-Actor", actor.id());
        HttpResponse<InputStream> response;
        byte[] body;
        try {
            response = http.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream stream = response.body()) {
                body = stream.readNBytes(MAX_RESPONSE + 1);
            }
        } catch (IOException e) {
            log.warn("ассистент недоступен для консоли: {}", e.getClass().getSimpleName());
            throw new AdminException(HttpStatus.BAD_GATEWAY, "assistant_unavailable");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AdminException(HttpStatus.BAD_GATEWAY, "assistant_unavailable");
        }
        if (body.length > MAX_RESPONSE) {
            log.warn("ассистент вернул ответ больше предела {} байт", MAX_RESPONSE);
            throw new AdminException(HttpStatus.BAD_GATEWAY, "assistant_response_too_large", MAX_RESPONSE / 1024 / 1024);
        }
        String method = request.getMethod();
        if (!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) {
            // В журнал — только статус: в ответах и запросах замера могут быть тексты вопросов
            audit.record(actor, "assistant." + method.toLowerCase(Locale.ROOT), "assistant", rest, null,
                    Map.of("status", response.statusCode()));
        }
        String type = response.headers().firstValue("Content-Type").orElse(MediaType.APPLICATION_JSON_VALUE);
        return ResponseEntity.status(response.statusCode()).header("Content-Type", type).body(body);
    }
}
