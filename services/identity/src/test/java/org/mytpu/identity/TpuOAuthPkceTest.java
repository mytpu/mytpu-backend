package org.mytpu.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

class TpuOAuthPkceTest {
    private static final URI WEB = URI.create("https://mytpu.example.invalid");
    private static final String CLIENT = "local+client";
    private static final String CLIENT_SECRET = "test credentials +&=";
    private static final String ACCESS = "test-access";
    private static final String REFRESH = "test-refresh+&=";
    private static final String CODE = "authorization+code&=";
    private final JsonMapper json = new JsonMapper();
    private final AtomicLong time = new AtomicLong();
    private final AtomicInteger tokenRequests = new AtomicInteger();
    private final Map<String, String> challenges = new ConcurrentHashMap<>();
    private HttpServer server;
    private URI base;
    private TpuOAuthProvider provider;
    private Sessions sessions;
    private AuthController auth;

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/access_token", this::tokenEndpoint);
        server.createContext("/user", request -> {
            boolean valid = "GET".equals(request.getRequestMethod())
                    && ("Bearer " + ACCESS).equals(request.getRequestHeaders().getFirst("Authorization"));
            respond(request, valid ? 200 : 401, valid ? """
                    {"user_id":42,"full_name":"Fixture Student","email":"test@example.invalid"}
                    """ : "{}");
        });
        server.start();
        base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        var settings = new IdentitySettings(WEB, WEB, WEB.resolve("/auth/return"), CLIENT, CLIENT_SECRET, "cli_test");
        provider = new TpuOAuthProvider(settings, json, base);
        sessions = new Sessions(provider);
        auth = new AuthController(settings, provider, new LoginAttempts(time::get), sessions, json);
    }

    @AfterEach
    void stopStub() {
        server.stop(0);
    }

    @Test
    void matchesRfc7636S256Example() {
        assertThat(AuthSecrets.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
                .isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
    }

    @Test
    void webStateIsBoundToBrowserAndVerifierAndIsSingleUse() {
        var first = auth.startWeb();
        var second = auth.startWeb();
        String state = register(first);
        String otherState = register(second);
        assertThat(challenges.get(state)).isNotEqualTo(challenges.get(otherState));
        assertThat(auth.callback(state, CODE, null, loginCookie(second), null).getStatusCode().value())
                .isEqualTo(400);
        assertThat(tokenRequests.get()).isZero();

        var callback = auth.callback(state, CODE, null, loginCookie(first), null);
        assertThat(callback.getHeaders().getLocation()).isEqualTo(WEB.resolve("/"));
        String session = cookie(callback, AuthController.SESSION);
        assertThat(auth.me(session, null).getBody().id()).isEqualTo("42");
        assertThat(sessions.academicCredentials(session, false, "cli_test").ownerId()).isEqualTo("42");
        assertThat(sessions.academicCredentials(session, false, "cli_test").accessToken()).isEqualTo(ACCESS);
        assertThat(sessions.academicCredentials(session, false, "wrong-app")).isNull();
        assertThat(auth.callback(state, CODE, null, loginCookie(first), null).getStatusCode().value()).isEqualTo(400);
        assertThat(tokenRequests.get()).isEqualTo(1);
    }

    @Test
    void androidHandoffAndTpuPkceUseDifferentVerifiers() throws Exception {
        String appVerifier = AuthSecrets.generate();
        String appChallenge = AuthSecrets.challenge(appVerifier);
        var start = auth.startMobile(appChallenge);
        String state = register(start);
        assertThat(challenges.get(state)).isNotEqualTo(appChallenge);

        var callback = auth.callback(state, CODE, null, loginCookie(start), null);
        URI target = callback.getHeaders().getLocation();
        assertThat(target.getPath()).isEqualTo("/auth/return");
        var handoff = parameters(target.getRawQuery());
        assertThat(handoff.keySet()).containsExactlyInAnyOrder("attempt", "code");
        assertThat(handoff.get("attempt")).isEqualTo(appChallenge);
        assertThat(exchangeApp(handoff.get("code"), AuthSecrets.generate()).getStatusCode().value()).isEqualTo(401);
        var result = exchangeApp(handoff.get("code"), appVerifier);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(auth.me(null, "Bearer " + result.getBody().token()).getBody().id()).isEqualTo("42");
        assertThat(sessions.academicCredentials(result.getBody().token(), true, "cli_test").accessToken())
                .isEqualTo(ACCESS);
        assertThat(exchangeApp(handoff.get("code"), appVerifier).getStatusCode().value()).isEqualTo(401);
        assertThat(tokenRequests.get()).isEqualTo(1);
    }

    @Test
    void expiredOrCanceledStateNeverReachesTheTokenEndpoint() {
        var expired = auth.startWeb();
        String expiredState = register(expired);
        time.addAndGet(LoginAttempts.LIFETIME.toNanos());
        assertThat(auth.callback(expiredState, CODE, null, loginCookie(expired), null).getStatusCode().value())
                .isEqualTo(400);
        var canceled = auth.startWeb();
        String canceledState = register(canceled);
        assertThat(auth.callback(canceledState, null, "access_denied", loginCookie(canceled), null)
                .getHeaders().getLocation()).isEqualTo(WEB.resolve("/?login_error=1"));
        assertThat(auth.callback(canceledState, CODE, null, loginCookie(canceled), null).getStatusCode().value())
                .isEqualTo(400);
        assertThat(tokenRequests.get()).isZero();
    }

    @Test
    void rejectedVerifierFailsClosedWithoutSessionOrRetry() {
        var start = auth.startWeb();
        String state = register(start);
        // Model the upstream rejection path with a challenge that does not match this transaction.
        challenges.put(state, AuthSecrets.challenge(AuthSecrets.generate()));
        var rejected = auth.callback(state, CODE, null, loginCookie(start), null);
        assertThat(rejected.getHeaders().getLocation()).isEqualTo(WEB.resolve("/?login_error=1"));
        assertThat(rejected.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE))
                .noneMatch(value -> value.startsWith(AuthController.SESSION + "="));
        assertThat(auth.callback(state, CODE, null, loginCookie(start), null).getStatusCode().value()).isEqualTo(400);
        assertThat(tokenRequests.get()).isEqualTo(1);
        assertThatThrownBy(() -> provider.exchange(CODE, state, "invalid"))
                .isInstanceOf(OAuthProvider.Failure.class);
        assertThat(tokenRequests.get()).isEqualTo(1);
    }

    @Test
    void refreshUsesPostFormAndNeedsNoVerifier() {
        var response = provider.refresh(new OAuthProvider.Tokens("expired", REFRESH, Instant.EPOCH));
        assertThat(response.access()).isEqualTo(ACCESS);
        assertThat(tokenRequests.get()).isEqualTo(1);
    }

    @Test
    void attemptDiagnosticsDoNotPrintVerifierOrBinding() {
        var store = new LoginAttempts();
        String browser = AuthSecrets.generate();
        var started = store.begin(browser, null);
        var attempt = store.consume(started.state(), browser);
        assertThat(attempt.toString()).doesNotContain(attempt.tpuVerifier(), browser);
        assertThat(store.consume(started.state(), browser)).isNull();
    }

    private String register(ResponseEntity<Void> start) {
        URI target = start.getHeaders().getLocation();
        assertThat(target.getPath()).isEqualTo("/authorize");
        var query = parameters(target.getRawQuery());
        assertThat(query.keySet()).containsExactlyInAnyOrder("client_id", "redirect_uri", "response_type",
                "state", "code_challenge", "code_challenge_method");
        assertThat(query).containsEntry("client_id", CLIENT).containsEntry("response_type", "code")
                .containsEntry("redirect_uri", WEB.resolve(IdentitySettings.CALLBACK).toString())
                .containsEntry("code_challenge_method", "S256");
        assertThat(query.get("code_challenge")).matches("[A-Za-z0-9_-]{43}");
        challenges.put(query.get("state"), query.get("code_challenge"));
        return query.get("state");
    }

    private void tokenEndpoint(HttpExchange request) throws IOException {
        tokenRequests.incrementAndGet();
        boolean post = "POST".equals(request.getRequestMethod());
        var form = parameters(post ? new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)
                : request.getRequestURI().getRawQuery());
        boolean credentials = CLIENT.equals(form.get("client_id")) && CLIENT_SECRET.equals(form.get("client_secret"));
        boolean refresh = post && request.getRequestURI().getRawQuery() == null
                && "application/x-www-form-urlencoded".equals(request.getRequestHeaders().getFirst("Content-Type"))
                && "refresh_token".equals(form.get("grant_type"))
                && REFRESH.equals(form.get("refresh_token")) && form.size() == 4;
        boolean exchangeRequest = post && request.getRequestURI().getRawQuery() == null
                && "application/x-www-form-urlencoded".equals(request.getRequestHeaders().getFirst("Content-Type"));
        String verifier = form.get("code_verifier");
        boolean login = exchangeRequest && "authorization_code".equals(form.get("grant_type")) && CODE.equals(form.get("code"))
                && WEB.resolve(IdentitySettings.CALLBACK).toString().equals(form.get("redirect_uri"))
                && AuthSecrets.valid(verifier) && form.get("state") != null && form.size() == 7
                && AuthSecrets.challenge(verifier).equals(challenges.remove(form.get("state")));
        if (credentials && (refresh || login)) {
            respond(request, 200, json.writeValueAsString(Map.of("access_token", ACCESS, "refresh_token", REFRESH,
                    "expires_in", 600)));
        } else {
            respond(request, 400, "{\"error\":\"invalid_grant\"}");
        }
    }

    private static Map<String, String> parameters(String encoded) {
        Map<String, String> result = new HashMap<>();
        if (encoded == null || encoded.isEmpty()) {
            return result;
        }
        for (String part : encoded.split("&")) {
            int equals = part.indexOf('=');
            result.put(part.substring(0, equals), URLDecoder.decode(part.substring(equals + 1), StandardCharsets.UTF_8));
        }
        return result;
    }

    private static void respond(HttpExchange request, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        request.getResponseHeaders().set("Content-Type", "application/json");
        request.sendResponseHeaders(status, bytes.length);
        try (var out = request.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String loginCookie(ResponseEntity<Void> response) {
        return cookie(response, "__Host-mytpu_login");
    }

    private static String cookie(ResponseEntity<Void> response, String name) {
        return response.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE).stream()
                .filter(value -> value.startsWith(name + "="))
                .map(value -> value.substring(name.length() + 1, value.indexOf(';')))
                .findFirst().orElseThrow();
    }

    private ResponseEntity<AuthController.MobileSession> exchangeApp(String code, String verifier) throws Exception {
        var request = new MockHttpServletRequest();
        request.setContent(json.writeValueAsBytes(Map.of("code", code, "verifier", verifier)));
        return auth.exchange(request);
    }
}
