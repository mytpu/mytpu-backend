package org.mytpu.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ответ провайдера ТПУ читается с пределом: профиль и токены — единицы килобайт, а ответ целиком в память
 * (и тем более ответ в десятки мегабайт) не должен занимать кучу identity.
 */
class TpuOAuthProviderTest {
    private static final String VERIFIER = "A".repeat(43);
    private static final int MAX_RESPONSE = 64 * 1024;

    private HttpServer server;

    private TpuOAuthProvider provider(String body, int status) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
            exchange.close();
        });
        server.start();
        IdentitySettings settings = new IdentitySettings(URI.create("https://app.tpu.ru"), URI.create("https://app.tpu.ru"),
                URI.create("mytpu://auth"), "client", "secret", "application");
        return new TpuOAuthProvider(settings, JsonMapper.builder().build(),
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void readsTokensFromSmallAnswer() throws Exception {
        TpuOAuthProvider provider = provider("{\"access_token\":\"a\",\"refresh_token\":\"r\",\"expires_in\":600}", 200);

        OAuthProvider.Tokens tokens = provider.exchange("code", "state", VERIFIER);

        assertThat(tokens.access()).isEqualTo("a");
        assertThat(tokens.refresh()).isEqualTo("r");
    }

    @Test
    void refusesAnswerBiggerThanLimit() throws Exception {
        TpuOAuthProvider provider = provider("{\"access_token\":\"" + "b".repeat(MAX_RESPONSE + 1) + "\"}", 200);

        assertThatThrownBy(() -> provider.exchange("code", "state", VERIFIER))
                .isInstanceOf(OAuthProvider.Failure.class);
    }

    @Test
    void buildsPhotoUrlFromLichnostId() throws Exception {
        TpuOAuthProvider provider = provider("""
                {"user_id":42,"full_name":"Fixture Student","email":"test@example.invalid","lichnost_id":697085}
                """, 200);

        OAuthProvider.Profile profile = provider.profile(
                new OAuthProvider.Tokens("access", "refresh", Instant.now().plusSeconds(600)));

        assertThat(profile.photo())
                .isEqualTo("https://staff.tpu.ru/personal/show-photo-personality?lid=697085");
        assertThat(profile.login()).isEmpty();
    }

    @Test
    void readsLoginFromProfileWhenPresent() throws Exception {
        TpuOAuthProvider provider = provider("""
                {"user_id":42,"full_name":"Fixture Student","email":"test@example.invalid","login":"student42"}
                """, 200);

        OAuthProvider.Profile profile = provider.profile(
                new OAuthProvider.Tokens("access", "refresh", Instant.now().plusSeconds(600)));

        assertThat(profile.login()).isEqualTo("student42");
    }

    @Test
    void refreshSendsCredentialsInPostBody() throws Exception {
        byte[] reply = "{\"access_token\":\"a\",\"refresh_token\":\"r\",\"expires_in\":600}"
                .getBytes(StandardCharsets.UTF_8);
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> query = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/access_token", exchange -> {
            method.set(exchange.getRequestMethod());
            query.set(exchange.getRequestURI().getRawQuery());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, reply.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(reply);
            }
            exchange.close();
        });
        server.start();
        IdentitySettings settings = new IdentitySettings(URI.create("https://app.tpu.ru"), URI.create("https://app.tpu.ru"),
                URI.create("mytpu://auth"), "client", "secret", "application");
        TpuOAuthProvider provider = new TpuOAuthProvider(settings, JsonMapper.builder().build(),
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()));

        provider.refresh(new OAuthProvider.Tokens("access", "refresh-value", Instant.now().plusSeconds(600)));

        assertThat(method.get()).isEqualTo("POST");
        assertThat(query.get()).isNull();
        assertThat(body.get()).contains("grant_type=refresh_token", "refresh_token=refresh-value",
                "client_secret=secret");
    }
}
