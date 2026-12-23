package org.mytpu.identity;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@org.springframework.context.annotation.Profile("!mock")
class TpuOAuthProvider implements OAuthProvider {
    private static final URI TPU = URI.create("https://oauth.tpu.ru");
    private static final int MAX_RESPONSE = 64 * 1024;

    /**
     * Вход в аудитории: обмен кода и профиль ждут место до 10 секунд, а не отдают login_error девятому
     * одновременному пользователю. Сам провайдер ТПУ не нагружаем больше 32 параллельными вызовами.
     */
    private final Semaphore providerCalls = new Semaphore(32);
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final IdentitySettings settings;
    private final JsonMapper json;
    private final URI base;

    @Autowired
    TpuOAuthProvider(IdentitySettings settings, JsonMapper json) {
        this(settings, json, TPU);
    }

    TpuOAuthProvider(IdentitySettings settings, JsonMapper json, URI base) {
        this.settings = settings;
        this.json = json;
        this.base = base;
    }

    @Override
    public URI authorize(String state, String tpuChallenge) {
        return uri("/authorize?client_id={id}&redirect_uri={callback}&response_type=code&state={state}"
                        + "&code_challenge={challenge}&code_challenge_method=S256",
                settings.clientId(), settings.callback(), state, tpuChallenge);
    }

    @Override
    public Tokens exchange(String code, String state, String tpuVerifier) {
        if (!AuthSecrets.valid(tpuVerifier)) {
            throw new Failure(true);
        }
        return tokens(postTokenForm(Map.of("client_id", settings.clientId(), "client_secret", settings.clientSecret(),
                "redirect_uri", settings.callback().toASCIIString(), "grant_type", "authorization_code",
                "code", code, "state", state, "code_verifier", tpuVerifier)));
    }

    @Override
    public Tokens refresh(Tokens tokens) {
        return tokens(postTokenForm(Map.of("client_id", settings.clientId(), "client_secret", settings.clientSecret(),
                "grant_type", "refresh_token", "refresh_token", tokens.refresh())));
    }

    @Override
    public Profile profile(Tokens tokens) {
        JsonNode body = send(request(base.resolve("/user"))
                .header("Authorization", "Bearer " + tokens.access()).GET().build());
        String lichnostId = body.path("lichnost_id").asText("");
        String photo = lichnostId.isBlank() ? null
                : "https://staff.tpu.ru/personal/show-photo-personality?lid="
                        + URLEncoder.encode(lichnostId, StandardCharsets.UTF_8);
        return new Profile(field(body, "user_id"), field(body, "full_name"), body.path("email").asText(""), photo,
                optionalLogin(body));
    }

    @Override
    public URI logout(URI redirect) {
        return uri("/auth/logout?redirect={redirect}", redirect);
    }

    /** Логин — необязательное поле: старый ответ без него не должен ломать вход. */
    private static String optionalLogin(JsonNode body) {
        String login = body.path("login").asText("").strip();
        return login.length() <= 128 ? login : "";
    }

    private JsonNode postTokenForm(Map<String, String> parameters) {
        // POST keeps the one-time verifier and exchange credentials out of the URL.
        String form = parameters.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return send(request(base.resolve("/access_token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build());
    }

    private Tokens tokens(JsonNode body) {
        long expires = body.path("expires_in").asLong(0);
        if (expires <= 0 || expires > 31_536_000) {
            throw new Failure("invalid_grant".equals(body.path("error").asText()));
        }
        return new Tokens(field(body, "access_token"), field(body, "refresh_token"),
                Instant.now().plusSeconds(expires));
    }

    private static HttpRequest.Builder request(URI uri) {
        return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8)).header("Accept", "application/json");
    }

    private JsonNode send(HttpRequest request) {
        boolean acquired;
        try {
            acquired = providerCalls.tryAcquire(10, TimeUnit.SECONDS);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new Failure(false);
        }
        if (!acquired) {
            throw new Failure(false);
        }
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            // Профиль и токены — единицы килобайт: ответ читаем с пределом, а не целиком в память
            try (InputStream body = response.body()) {
                if (response.statusCode() >= 400 && response.statusCode() < 500) {
                    throw new Failure(response.statusCode() == 400 || response.statusCode() == 401);
                }
                if (response.statusCode() != 200) {
                    throw new Failure(false);
                }
                byte[] bytes = body.readNBytes(MAX_RESPONSE + 1);
                if (bytes.length > MAX_RESPONSE) {
                    throw new Failure(false);
                }
                return json.readTree(bytes);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure(false);
        } catch (IOException | RuntimeException e) {
            if (e instanceof Failure failure) {
                throw failure;
            }
            throw new Failure(false);
        } finally {
            providerCalls.release();
        }
    }

    private static String field(JsonNode body, String name) {
        String value = body.path(name).asText("");
        if (value.isBlank()) {
            throw new Failure(false);
        }
        return value;
    }

    private URI uri(String template, Object... values) {
        return UriComponentsBuilder.fromUriString(base + template).encode().buildAndExpand(values).toUri();
    }
}
