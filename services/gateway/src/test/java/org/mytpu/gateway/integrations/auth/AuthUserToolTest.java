package org.mytpu.gateway.integrations.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mytpu.gateway.runtime.Messages;
import org.mytpu.tool.api.CallContext;
import org.mytpu.tool.api.Channel;
import org.mytpu.tool.api.ErrorCode;
import org.mytpu.tool.api.ToolException;
import org.mytpu.tool.api.ToolResult;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.json.JsonMapper;

class AuthUserToolTest {
    private static final String SESSION = "a".repeat(43);
    private static final String SERVICE_KEY = "b".repeat(43);
    private static final String API_KEY = "test-api-key";

    private HttpServer server;

    @AfterEach
    void cleanup() {
        RequestContextHolder.resetRequestAttributes();
        if (server != null) server.stop(0);
    }

    @Test
    void returnsTheRealProfileShapeWithMasksAndPublicIdentifiers() throws Exception {
        AtomicReference<String> identityKey = new AtomicReference<>();
        AtomicReference<String> apiAuth = new AtomicReference<>();
        AtomicReference<String> apiKey = new AtomicReference<>();
        server = server();
        server.createContext("/internal/tpu/credentials", exchange -> {
            identityKey.set(exchange.getRequestHeaders().getFirst("X-MyTPU-Service-Key"));
            respond(exchange, 200, "{\"ownerId\":\"309258\",\"accessToken\":\"tpu-token\"}");
        });
        server.createContext("/v2/auth/user", exchange -> {
            apiAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            apiKey.set(exchange.getRequestHeaders().getFirst("apikey"));
            respond(exchange, 200, """
                    {"user_id":309258,"lichnost_id":697085,
                     "lichnost":{"familiya":"Шумов","imya":"Владимир","otchestvo":"Евгеньевич"},
                     "email":"ves33@tpu.ru","message":"OK","code":200}
                    """);
        });
        server.start();

        AuthUserTool tool = tool();

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new jakarta.servlet.http.Cookie("__Host-mytpu_session", SESSION));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        ToolResult<AuthUserTool.Profile> result = tool.call(context(), new AuthUserTool.Input());

        assertThat(result).isInstanceOf(ToolResult.Ok.class);
        var profile = ((ToolResult.Ok<AuthUserTool.Profile>) result).answer().data();
        assertThat(profile.userId()).isEqualTo("309258");
        assertThat(profile.lichnostId()).isEqualTo("697085");
        assertThat(profile.fullName()).isEqualTo("Шумов Владимир Евгеньевич");
        assertThat(profile.email()).isEqualTo("ves33@tpu.ru");
        assertThat(identityKey.get()).isEqualTo(SERVICE_KEY);
        assertThat(apiAuth.get()).isEqualTo("Bearer tpu-token");
        assertThat(apiKey.get()).isEqualTo(API_KEY);
        assertThat(profile.toString()).isEqualTo("Profile");
    }

    @Test
    void rejectsWithoutSessionAndNeverLeaksTheToken() throws Exception {
        server = server();
        server.start();

        AuthUserTool tool = tool();
        assertThatThrownBy(() -> tool.call(context(), new AuthUserTool.Input()))
                .isInstanceOf(ToolException.class)
                .hasMessage("Нужна активная сессия входа через ТПУ.")
                .satisfies(error -> assertThat(((ToolException) error).code()).isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE));
    }

    @Test
    void rejectsExpiredSessionFromIdentity() throws Exception {
        server = server();
        server.createContext("/internal/tpu/credentials", exchange -> respond(exchange, 401, ""));
        server.start();

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-MyTPU-Session", SESSION);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        AuthUserTool tool = tool();
        assertThatThrownBy(() -> tool.call(context(), new AuthUserTool.Input()))
                .isInstanceOf(ToolException.class)
                .hasMessage("Сессия ТПУ истекла — войдите заново.");
    }

    private AuthUserTool tool() {
        JsonMapper json = JsonMapper.builder().build();
        URI identity = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/internal/tpu/credentials");
        URI api = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v2/auth/user");
        TpuAuthClient client = new TpuAuthClient(identity, api, API_KEY, SERVICE_KEY, json);
        return new AuthUserTool(client, messages());
    }

    private static HttpServer server() throws java.io.IOException {
        return HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static Messages messages() {
        var source = new StaticMessageSource();
        var ru = Locale.forLanguageTag("ru");
        source.addMessage("auth_user.summary", ru, "Пользователь ТПУ: {0}");
        source.addMessage("auth_user.public_summary", ru, "Данные пользователя ТПУ получены");
        source.addMessage("auth_user.error.session_required", ru, "Нужна активная сессия входа через ТПУ.");
        source.addMessage("auth_user.error.session_expired", ru, "Сессия ТПУ истекла — войдите заново.");
        source.addMessage("auth_user.error.token_unavailable", ru, "Не удалось получить доступ к данным пользователя ТПУ.");
        source.addMessage("auth_user.error.not_configured", ru, "Сервис API авторизации не настроен.");
        source.addMessage("auth_user.error.upstream_identity", ru, "Сервис входа ТПУ временно недоступен.");
        source.addMessage("auth_user.error.upstream_api", ru, "API ТПУ временно недоступен.");
        return new Messages(source);
    }

    private static CallContext context() {
        return new CallContext("309258", null, "test-client", Channel.MCP, java.util.Set.of("auth.read"), "req-1");
    }
}
