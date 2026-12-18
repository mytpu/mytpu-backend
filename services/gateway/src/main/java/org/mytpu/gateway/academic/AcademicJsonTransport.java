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

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("academic-live & !academic-mock")
class AcademicJsonTransport {
    private static final int MAX_BYTES = 512 * 1024;
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(3);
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
        try {
            var response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            int status = response.statusCode();
            if (status == 401) throw new AcademicSession.Failure(HttpStatus.UNAUTHORIZED, "session_required");
            if (status == 403) throw new AcademicSession.Failure(HttpStatus.FORBIDDEN, "academic_access_denied");
            if (status != 200) throw unavailable();
            JsonNode result = json.readTree(response.body());
            if (result == null || result.isNull() || result.path("code").asInt(0) >= 400) throw unavailable();
            return result;
        } catch (TimeoutException failure) {
            pending.cancel(true);
            throw new AcademicSession.Failure(HttpStatus.GATEWAY_TIMEOUT, "academic_timeout");
        } catch (InterruptedException failure) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof HttpTimeoutException) {
                throw new AcademicSession.Failure(HttpStatus.GATEWAY_TIMEOUT, "academic_timeout");
            }
            throw unavailable();
        } catch (tools.jackson.core.JacksonException failure) {
            throw unavailable();
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> body = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long bytes;

        @Override public CompletionStage<byte[]> getBody() { return body.getBody(); }
        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            body.onSubscribe(value);
        }
        @Override public void onNext(List<ByteBuffer> buffers) {
            bytes += buffers.stream().mapToLong(ByteBuffer::remaining).sum();
            if (bytes > MAX_BYTES) {
                subscription.cancel();
                body.onError(unavailable());
            } else {
                body.onNext(buffers);
            }
        }
        @Override public void onError(Throwable error) { body.onError(error); }
        @Override public void onComplete() { body.onComplete(); }
    }

    static AcademicSession.Failure unavailable() {
        return new AcademicSession.Failure(HttpStatus.SERVICE_UNAVAILABLE, "academic_unavailable");
    }
}
