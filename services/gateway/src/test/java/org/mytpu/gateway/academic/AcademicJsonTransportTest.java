package org.mytpu.gateway.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

class AcademicJsonTransportTest {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void mapsJsonCode401EvenOnHttp200() throws Exception {
        server = reply(200, "{\"code\":401}");
        var transport = new AcademicJsonTransport(new JsonMapper());
        URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/test?access_token=secret");

        assertThatThrownBy(() -> transport.request(uri, "GET", Map.of()))
                .isInstanceOfSatisfying(AcademicSession.Failure.class, failure -> {
                    assertThat(failure.status).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(failure.getMessage()).isEqualTo("session_required");
                });
    }

    @Test
    void logsPathAndStatusWithoutQueryString() throws Exception {
        server = reply(503, "{}");
        var transport = new AcademicJsonTransport(new JsonMapper());
        Logger logger = (Logger) LoggerFactory.getLogger(AcademicJsonTransport.class);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        logger.addAppender(events);
        try {
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort()
                    + "/api/test?access_token=secret&apiKey=key");
            assertThatThrownBy(() -> transport.request(uri, "GET", Map.of()))
                    .isInstanceOf(AcademicSession.Failure.class);
            assertThat(events.list).anySatisfy(event -> {
                assertThat(event.getFormattedMessage()).contains("/api/test", "503");
                assertThat(event.getFormattedMessage()).doesNotContain("secret", "access_token", "apiKey");
            });
        } finally {
            logger.detachAppender(events);
        }
    }

    private static HttpServer reply(int status, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
            exchange.close();
        });
        server.start();
        return server;
    }
}
