package org.mytpu.assistant.limits;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.mytpu.assistant.errors.ChatErrorHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;
import tools.jackson.databind.json.JsonMapper;

/** Проверяет ключ клиента. В режиме сессий контроллеры чата проверяют вход пользователя через identity. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ClientKeyFilter extends OncePerRequestFilter {
    private static final UrlPathHelper PATHS = new UrlPathHelper();
    private static final Set<String> SESSION_CHAT_PATHS = Set.of("/api/ai/chat", "/api/ai/chat/stream");
    private static final Pattern SESSION_TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final byte[] expected;
    private final String sessionOrigin;
    private final ChatErrorHandler errors;
    private final JsonMapper json;

    public ClientKeyFilter(@Value("${assistant_client_key:}") String key,
                           @Value("${mytpu.assistant.session-client-origin:}") String sessionOrigin,
                           @Value("${mytpu.assistant.identity-url:}") String identityUrl,
                           @Value("${mytpu.assistant.require-client-auth:false}") boolean requireClientAuth,
                           ChatErrorHandler errors, JsonMapper json) {
        if (requireClientAuth && key.isBlank() && sessionOrigin.isBlank()) {
            throw new IllegalArgumentException("Ассистенту нужен ключ клиента или настроенная авторизация по сессии");
        }
        if (!sessionOrigin.isBlank()) {
            URI origin = URI.create(sessionOrigin);
            URI identity = URI.create(identityUrl);
            if (!"https".equals(origin.getScheme()) || origin.getHost() == null || origin.getRawUserInfo() != null
                    || !origin.getPath().isEmpty() || origin.getRawQuery() != null || origin.getRawFragment() != null
                    || !"https".equals(identity.getScheme()) || identity.getHost() == null) {
                throw new IllegalArgumentException("Чату по сессии нужны HTTPS origin и HTTPS identity");
            }
        }
        this.sessionOrigin = sessionOrigin;
        this.expected = key.isBlank() ? null : key.trim().getBytes(StandardCharsets.UTF_8);
        this.errors = errors;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = PATHS.getPathWithinApplication(request);
        // /admin/** проверяет AssistantAdminKeyFilter по assistant_admin_key, а не ключом клиента чата
        if (path.equals("/admin") || path.startsWith("/admin/")) {
            return true;
        }
        if (expected == null && sessionOrigin.isBlank()) {
            return true;
        }
        return path.equals("/actuator/health") || path.startsWith("/actuator/health/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String given = request.getHeader("X-Assistant-Key");
        boolean validKey = expected != null && given != null
                && MessageDigest.isEqual(expected, given.trim().getBytes(StandardCharsets.UTF_8));
        if (!validKey && !sessionRequest(request)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write(json.writeValueAsString(errors.body("unauthorized")));
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean sessionRequest(HttpServletRequest request) {
        // Контроллер чата проверяет полномочия сессии прежде, чем вызвать модель.
        if (sessionOrigin.isBlank() || !"POST".equals(request.getMethod())
                || !SESSION_CHAT_PATHS.contains(PATHS.getPathWithinApplication(request))) {
            return false;
        }
        String authorization = request.getHeader("Authorization");
        if (authorization != null) {
            return authorization.startsWith("Bearer ")
                    && SESSION_TOKEN.matcher(authorization.substring(7)).matches();
        }
        if (!sessionOrigin.equals(request.getHeader("Origin")) || request.getCookies() == null) {
            return false;
        }
        for (Cookie cookie : request.getCookies()) {
            if ("__Host-mytpu_session".equals(cookie.getName())
                    && SESSION_TOKEN.matcher(cookie.getValue()).matches()) {
                return true;
            }
        }
        return false;
    }
}
