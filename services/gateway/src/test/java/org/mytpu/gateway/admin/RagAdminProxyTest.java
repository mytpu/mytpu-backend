package org.mytpu.gateway.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mytpu.gateway.access.ApiClient;
import org.mytpu.gateway.access.McpKeyFilter;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

class RagAdminProxyTest {
    private HttpServer rag;
    private AdminAuditLog audit;
    private RagAdminProxy proxy;
    private ApiClient admin;

    @BeforeEach
    void setUp() throws Exception {
        rag = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        rag.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        rag.start();
        audit = mock(AdminAuditLog.class);
        proxy = new RagAdminProxy("http://127.0.0.1:" + rag.getAddress().getPort(), "rag-key", audit,
                mock(RagPageFetcher.class), JsonMapper.builder().build(), 1024);
        admin = mock(ApiClient.class);
        when(admin.id()).thenReturn("cli_admin");
    }

    @AfterEach
    void tearDown() {
        rag.stop(0);
    }

    private MockHttpServletRequest request(String method, String path, String json) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/admin/api/rag" + path);
        request.setContentType("application/json");
        request.setContent(json.getBytes(StandardCharsets.UTF_8));
        request.setAttribute(McpKeyFilter.CLIENT_ATTRIBUTE, admin);
        return request;
    }

    @Test
    void playgroundSearchIsNotAnAdminAction() throws Exception {
        var response = proxy.proxy(request("POST", "/playground", "{\"query\":\"бассейн\",\"access\":\"public\"}"));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        verify(audit, never()).record(any(), any(), any(), any(), any(), any());
    }

    @Test
    void documentChangeIsRecorded() throws Exception {
        proxy.proxy(request("PUT", "/documents/42", "{\"status\":\"disabled\"}"));

        verify(audit).record(eq(admin), eq("rag.put"), eq("rag"), eq("/documents/42"), any(), any());
    }

    // Сырая строка query не должна превращаться в 500 из URI.create — это ошибка запроса
    @ParameterizedTest
    @ValueSource(strings = {"filter=%zz", "q=1#frag"})
    void unparsableQueryIsRejectedWithBadRequest(String query) {
        MockHttpServletRequest request = request("GET", "/documents", "");
        request.setQueryString(query);

        assertThatThrownBy(() -> proxy.proxy(request)).isInstanceOfSatisfying(AdminException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(e.code()).isEqualTo("rag_query_invalid");
        });
    }

    @Test
    void tooLongQueryIsRejected() {
        MockHttpServletRequest request = request("GET", "/documents", "");
        request.setQueryString("filter=" + "x".repeat(5000));

        assertThatThrownBy(() -> proxy.proxy(request)).isInstanceOfSatisfying(AdminException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(e.code()).isEqualTo("rag_query_invalid");
        });
    }

    // Ответ rag читается с пределом: иначе большой ответ занимает память шлюза целиком
    @Test
    void oversizedAnswerIsRefused() throws Exception {
        HttpServer big = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        big.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = new byte[4096];
            java.util.Arrays.fill(body, (byte) 'a');
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        big.start();
        try {
            RagAdminProxy tight = new RagAdminProxy("http://127.0.0.1:" + big.getAddress().getPort(), "rag-key", audit,
                    mock(RagPageFetcher.class), JsonMapper.builder().build(), 1024);
            assertThatThrownBy(() -> tight.proxy(request("GET", "/documents", "")))
                    .isInstanceOfSatisfying(AdminException.class, e -> {
                        assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
                        assertThat(e.code()).isEqualTo("rag_response_too_large");
                    });
        } finally {
            big.stop(0);
        }
    }
}
