package org.mytpu.gateway.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mytpu.gateway.access.ApiClient;
import org.mytpu.gateway.access.McpKeyFilter;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

class AssistantAdminProxyTest {
    private HttpServer assistant;
    private AdminAuditLog audit;
    private AssistantAdminProxy proxy;
    private ApiClient admin;
    private final AtomicReference<String> seenPath = new AtomicReference<>();
    private final AtomicReference<String> seenKey = new AtomicReference<>();
    private final AtomicReference<String> seenQuery = new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception {
        assistant = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        assistant.createContext("/", exchange -> {
            seenPath.set(exchange.getRequestURI().getPath());
            seenQuery.set(exchange.getRequestURI().getRawQuery());
            seenKey.set(exchange.getRequestHeaders().getFirst("X-Internal-Key"));
            exchange.getRequestBody().readAllBytes();
            byte[] body = "{\"questions\":[],\"total\":0}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        assistant.start();
        audit = mock(AdminAuditLog.class);
        proxy = new AssistantAdminProxy("http://127.0.0.1:" + assistant.getAddress().getPort(), "assistant-key", audit);
        admin = mock(ApiClient.class);
        when(admin.id()).thenReturn("cli_admin");
    }

    @AfterEach
    void tearDown() {
        assistant.stop(0);
    }

    private MockHttpServletRequest request(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/admin/api/assistant" + path);
        request.setAttribute(McpKeyFilter.CLIENT_ATTRIBUTE, admin);
        return request;
    }

    @Test
    void forwardsToAssistantAdminWithInternalKeyAndDoesNotAuditRead() {
        var request = request("GET", "/eval/questions");
        request.setQueryString("x=1");
        var response = proxy.proxy(request);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).contains("\"total\":0");
        assertThat(seenPath.get()).isEqualTo("/admin/eval/questions");
        assertThat(seenQuery.get()).isEqualTo("x=1");
        assertThat(seenKey.get()).isEqualTo("assistant-key");
        verify(audit, never()).record(any(), any(), any(), any(), any(), any());
    }

    @Test
    void importIsAuditedWithoutQuestionTexts() {
        proxy.proxy(request("POST", "/eval/questions/import"));

        verify(audit).record(eq(admin), eq("assistant.post"), eq("assistant"), eq("/eval/questions/import"),
                isNull(), eq(java.util.Map.of("status", 200)));
    }

    @Test
    void missingKeyIsServiceUnavailable() {
        var withoutKey = new AssistantAdminProxy("http://127.0.0.1:" + assistant.getAddress().getPort(), " ", audit);

        assertThatThrownBy(() -> withoutKey.proxy(request("GET", "/eval/questions")))
                .isInstanceOfSatisfying(AdminException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.code()).isEqualTo("assistant_key_missing");
                });
    }

    @Test
    void unavailableAssistantIsBadGateway() {
        assistant.stop(0);
        var broken = new AssistantAdminProxy("http://127.0.0.1:" + assistant.getAddress().getPort(), "key", audit);

        assertThatThrownBy(() -> broken.proxy(request("GET", "/eval/questions")))
                .isInstanceOfSatisfying(AdminException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.code()).isEqualTo("assistant_unavailable");
                });
    }
}
