package org.mytpu.gateway.academic;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.mytpu.gateway.access.PathRoles;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

@Component
@Profile({"academic-mock", "schedule-demo", "academic-live"})
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
class AcademicTlsFilter extends OncePerRequestFilter {
    private static final UrlPathHelper PATHS = new UrlPathHelper();

    AcademicTlsFilter(@Value("${server.ssl.enabled:false}") boolean tlsEnabled,
                      @Value("${server.forward-headers-strategy:none}") String forwardedHeaders,
                      Environment environment) {
        if (!"none".equalsIgnoreCase(forwardedHeaders)
                || (!tlsEnabled && !environment.matchesProfiles("issue-key"))) {
            throw new IllegalStateException("Демо-шлюзу нужен собственный TLS: server.ssl.enabled=true, "
                    + "server.forward-headers-strategy=none");
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = PATHS.getPathWithinApplication(request);
        return !PathRoles.isMcp(path) && !PathRoles.isChat(path) && !PathRoles.isAcademicApp(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.isSecure()) {
            chain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"https_required\"}");
    }
}
