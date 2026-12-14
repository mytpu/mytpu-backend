package org.mytpu.gateway.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

class UserSessionTest {
    private static final String SESSION = "a".repeat(43);
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void resolvesTheUserFromTheSessionCookie() throws Exception {
        AtomicReference<String> cookie = new AtomicReference<>();
        server = server("/api/auth/session", exchange -> {
            cookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
            respond(exchange, 200, "{\"id\":\"309258\",\"applicationId\":\"app\"}");
        });

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("__Host-mytpu_session", SESSION));

        assertThat(session().userId(request)).contains("309258");
        assertThat(cookie.get()).isEqualTo("__Host-mytpu_session=" + SESSION);
    }

    @Test
    void resolvesTheUserFromTheMobileHeaderAsBearer() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        server = server("/api/auth/session", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, "{\"id\":\"42\",\"applicationId\":\"app\"}");
        });

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-MyTPU-Session", SESSION);

        assertThat(session().userId(request)).contains("42");
        assertThat(authorization.get()).isEqualTo("Bearer " + SESSION);
    }

    @Test
    void ignoresRequestsWithoutASessionOrWithAMalformedOne() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        server = server("/api/auth/session", exchange -> {
            calls.incrementAndGet();
            respond(exchange, 200, "{\"id\":\"1\"}");
        });

        assertThat(session().userId(new MockHttpServletRequest())).isEmpty();
        MockHttpServletRequest malformed = new MockHttpServletRequest();
        malformed.addHeader("X-MyTPU-Session", "short");
        assertThat(session().userId(malformed)).isEmpty();
        assertThat(calls.get()).isZero();
    }

    @Test
    void anExpiredSessionOrAFailedIdentityGivesNoUser() throws Exception {
        server = server("/api/auth/session", exchange -> respond(exchange, 401, ""));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("__Host-mytpu_session", SESSION));

        assertThat(session().userId(request)).isEmpty();
    }

    @Test
    void withoutIdentityConfiguredTheSessionIsIgnored() {
        UserSession session = new UserSession("", JsonMapper.builder().build());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("__Host-mytpu_session", SESSION));

        assertThat(session.userId(request)).isEmpty();
    }

    private UserSession session() {
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        return new UserSession(url, JsonMapper.builder().build());
    }

    private HttpServer server(String path, com.sun.net.httpserver.HttpHandler handler) throws java.io.IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(path, handler);
        server.start();
        return server;
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
