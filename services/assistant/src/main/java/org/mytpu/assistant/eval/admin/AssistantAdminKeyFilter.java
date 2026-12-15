package org.mytpu.assistant.eval.admin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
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

/**
 * Внутренний API {@code /admin/**} открыт только с ключом {@code assistant_admin_key} в {@code X-Internal-Key}.
 * Сравнение за постоянное время; пустой настроенный ключ — доступа нет.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class AssistantAdminKeyFilter extends OncePerRequestFilter {
    private static final UrlPathHelper PATHS = new UrlPathHelper();
    private static final String HEADER = "X-Internal-Key";

    private final byte[] expected;
    private final ChatErrorHandler errors;
    private final JsonMapper json;

    public AssistantAdminKeyFilter(@Value("${assistant_admin_key:}") String key,
                                   ChatErrorHandler errors, JsonMapper json) {
        this.expected = key == null || key.isBlank() ? null : key.trim().getBytes(StandardCharsets.UTF_8);
        this.errors = errors;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = PATHS.getPathWithinApplication(request);
        return !(path.equals("/admin") || path.startsWith("/admin/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String given = request.getHeader(HEADER);
        boolean valid = expected != null && given != null
                && MessageDigest.isEqual(expected, given.trim().getBytes(StandardCharsets.UTF_8));
        if (!valid) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write(json.writeValueAsString(errors.body("admin_unauthorized")));
            return;
        }
        chain.doFilter(request, response);
    }
}
