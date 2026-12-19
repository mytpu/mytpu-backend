package org.mytpu.gateway.academic;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("academic-live & !academic-mock")
class AcademicJsonTransport {
    private static final Logger log = LoggerFactory.getLogger(AcademicJsonTransport.class);
    private static final int MAX_BYTES = 512 * 1024;
    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(3);
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    AcademicJsonTransport(JsonMapper json) {
        this.json = json;
    }

    JsonNode request(URI uri, String method, Map<String, String> headers) {
        return request(uri, method, headers, DEFAULT_TIMEOUT);
    }

    /**
     * Запрос с отдельным таймаутом: публичный учебный план up.tpu.ru отвечает около 4 с,
     * то есть дольше общего лимита в 3 с, и без большего таймаута вид контроля не загружается.
     */
    JsonNode request(URI uri, String method, Map<String, String> headers, Duration timeout) {
        var request = HttpRequest.newBuilder(uri).timeout(timeout).header("Accept", "application/json")
                .method(method, HttpRequest.BodyPublishers.noBody());
        headers.forEach(request::header);
        var pending = http.sendAsync(request.build(), ignored -> new LimitedBody());
        String path = String.valueOf(uri.getPath());
        try {
            var response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            int status = response.statusCode();
            JsonNode result = null;
            int code = 0;
            Throwable parseError = null;
            try {
                byte[] body = response.body();
                if (body != null && body.length > 0) result = json.readTree(body);
                if (result != null && !result.isNull()) code = result.path("code").asInt(0);
            } catch (tools.jackson.core.JacksonException failure) {
                parseError = failure;
                // Ниже ответ будет отклонён как непригодный; статус и путь уже безопасны для журнала.
            }
            if (status == 401 || code == 401) {
                log.warn("Учебный API {} ответил 401 (HTTP {}, code={})", path, status, code);
                throw new AcademicSession.Failure(HttpStatus.UNAUTHORIZED, "session_required");
            }
            if (status == 403 || code == 403) {
                log.warn("Учебный API {} ответил 403 (HTTP {}, code={})", path, status, code);
                throw new AcademicSession.Failure(HttpStatus.FORBIDDEN, "academic_access_denied");
            }
            if (status != 200) {
                log.warn("Учебный API {} ответил HTTP {} (code={})", path, status, code);
                throw unavailable();
            }
            if (result == null || result.isNull()) {
                log.warn("Учебный API {} вернул непригодный ответ: HTTP {} code={} ({})",
                        path, status, code, parseError == null ? "empty" : parseError.getClass().getSimpleName());
                throw unavailable();
            }
            if (code >= 400) {
                log.warn("Учебный API {} вернул ошибку code={} (HTTP {})", path, code, status);
                throw unavailable();
            }
            return result;
        } catch (TimeoutException failure) {
            pending.cancel(true);
            log.warn("Учебный API {} не ответил за {} мс ({})",
                    path, timeout.toMillis(), failure.getClass().getSimpleName());
            throw new AcademicSession.Failure(HttpStatus.GATEWAY_TIMEOUT, "academic_timeout");
        } catch (InterruptedException failure) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            log.warn("Учебный API {} прерван ({})", path, failure.getClass().getSimpleName());
            throw unavailable();
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            if (cause instanceof HttpTimeoutException) {
                log.warn("Учебный API {} не ответил за {} мс ({})",
                        path, timeout.toMillis(), cause.getClass().getSimpleName());
                throw new AcademicSession.Failure(HttpStatus.GATEWAY_TIMEOUT, "academic_timeout");
            }
            log.warn("Учебный API {}: ошибка запроса ({})", path, cause.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> body = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long bytes;
        private boolean exceeded;

        @Override public CompletionStage<byte[]> getBody() { return body.getBody(); }
        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            body.onSubscribe(value);
        }
        @Override public void onNext(List<ByteBuffer> buffers) {
            if (exceeded) return;
            bytes += buffers.stream().mapToLong(ByteBuffer::remaining).sum();
            if (bytes > MAX_BYTES) {
                exceeded = true;
                subscription.cancel();
                body.onError(unavailable());
            } else {
                body.onNext(buffers);
            }
        }
        @Override public void onError(Throwable error) {
            if (!exceeded) body.onError(error);
        }
        @Override public void onComplete() {
            if (!exceeded) body.onComplete();
        }
    }

    static AcademicSession.Failure unavailable() {
        return new AcademicSession.Failure(HttpStatus.SERVICE_UNAVAILABLE, "academic_unavailable");
    }
}
