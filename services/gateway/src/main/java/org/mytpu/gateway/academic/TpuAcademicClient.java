package org.mytpu.gateway.academic;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.net.URI;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAdjusters;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
import org.mytpu.gateway.runtime.ClientRateLimit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

@Component
@Profile("academic-live & !academic-mock")
class TpuAcademicClient {
    private static final String BASE = "https://api.tpu.ru/v2";
    private static final String SCHEDULE_LIST_PATH = "/client/rasp/event/list";
    private static final String STUDY_PLAN_BASE = "https://up.tpu.ru/up-viewer/ru/rs/up/UPContentBySemestr/";
    private static final Map<String, String> PATHS = Map.of(
            "grades", "/client/student/attestation/journals",
            "attendance", "/client/student/attestation/absence",
            "absences", "/client/student/attestation/absence",
            "schedule", "/client/rasp/event/list");
    private final String appKey;
    private final String signingKey;
    private final String identityKey;
    private final URI identityEndpoint;
    private final URI identitySessionEndpoint;
    private final TpuAcademicContract contract;
    private final AcademicJsonTransport transport;
    private final ClientRateLimit limits;
    private final Semaphore slots;
    private final Duration queueTimeout;
    private final int appCallsPerMinute;
    private final Clock clock = Clock.system(ZoneId.of("Asia/Tomsk"));
    private final Cache<String, Map<String, String>> planCache = Caffeine.newBuilder()
            .maximumSize(256).expireAfterWrite(Duration.ofHours(12)).build();
    /** Расписание группы одинаково для всех её студентов: короткий кэш снимает дубли при открытии у всей аудитории. */
    private final Cache<String, JsonNode> scheduleCache = Caffeine.newBuilder()
            .maximumSize(256).expireAfterWrite(Duration.ofSeconds(30)).build();

    TpuAcademicClient(String identityUrl,
                      String identityKey, String appKey, String signingKey, String contract, JsonMapper json,
                      AcademicJsonTransport transport, ClientRateLimit limits) {
        this(identityUrl, identityKey, appKey, signingKey, contract, json, transport, limits, 32,
                8000, 3000);
    }

    @Autowired
    TpuAcademicClient(@Value("${GATEWAY_IDENTITY_URL:}") String identityUrl,
                      @Value("${academic_identity_key:}") String identityKey,
                      @Value("${tpu_academic_api_key:}") String appKey,
                      @Value("${tpu_academic_signing_key:}") String signingKey,
                      @Value("${tpu_academic_contract:${TPU_ACADEMIC_CONTRACT:}}") String contract, JsonMapper json,
                      AcademicJsonTransport transport, ClientRateLimit limits,
                      @Value("${mytpu.gateway.academic.max-concurrent:32}") int maxConcurrent,
                      @Value("${mytpu.gateway.academic.queue-wait-ms:8000}") long queueWaitMs,
                      @Value("${mytpu.gateway.academic.app-calls-per-minute:3000}") int appCallsPerMinute) {
        URI identity = URI.create(identityUrl);
        if (!"https".equals(identity.getScheme()) || identity.getHost() == null || identity.getRawUserInfo() != null
                || identity.getRawQuery() != null || identity.getRawFragment() != null
                || !identityKey.matches("[A-Za-z0-9_-]{43}") || appKey.isBlank() || signingKey.isBlank()) {
            throw new IllegalStateException("Для academic-live нужны HTTPS identity и секреты учебного API");
        }
        if (maxConcurrent <= 0 || queueWaitMs < 0 || appCallsPerMinute <= 0) {
            throw new IllegalStateException("Некорректные лимиты учебного API");
        }
        this.identityEndpoint = identity.resolve("/internal/academic/credentials");
        this.identitySessionEndpoint = identity.resolve("/api/auth/session");
        this.identityKey = identityKey;
        this.appKey = appKey;
        this.signingKey = signingKey;
        this.contract = new TpuAcademicContract(contract, json);
        this.transport = transport;
        this.limits = limits;
        this.slots = new Semaphore(maxConcurrent, true);
        this.queueTimeout = Duration.ofMillis(queueWaitMs);
        this.appCallsPerMinute = appCallsPerMinute;
    }

    AcademicMockData.Answer read(HttpServletRequest request, String resource, String application) {
        String path = PATHS.get(resource);
        if (path == null) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
        LocalDate requestedWeek = requestedWeek(request, resource);
        if (!acquire()) {
            throw new AcademicSession.Failure(HttpStatus.TOO_MANY_REQUESTS, "rate_limited");
        }
        try {
            var headers = new HashMap<>(AcademicSession.sessionHeaders(request));
            headers.put("X-MyTPU-Academic-Key", identityKey);
            headers.put("X-MyTPU-Application", application);
            var credentials = transport.request(identityEndpoint, "POST", headers);
            String owner = credentials.path("ownerId").asText("");
            String token = credentials.path("accessToken").asText("");
            if (owner.isBlank() || token.isBlank() || token.length() > 4096) throw AcademicJsonTransport.unavailable();
            if (owner.length() > 128 || !limits.allow("academic-user:" + application + ':' + owner)
                    || !limits.allow("academic-app:" + application, appCallsPerMinute)) {
                throw new AcademicSession.Failure(HttpStatus.TOO_MANY_REQUESTS, "rate_limited");
            }

            JsonNode profile = get("/auth/user", token, Map.of());
            if (!owner.equals(contract.profileValue(profile, "ownerId"))) {
                throw new AcademicSession.Failure(HttpStatus.FORBIDDEN, "academic_access_denied");
            }
            JsonNode items = fetchResource(resource, token, profile, requestedWeek);
            var active = transport.request(identitySessionEndpoint, "GET", AcademicSession.sessionHeaders(request));
            if (!owner.equals(active.path("id").asText(null)) || !application.equals(active.path("applicationId").asText(null))) {
                throw new AcademicSession.Failure(HttpStatus.FORBIDDEN, "academic_access_denied");
            }
            return new AcademicMockData.Answer("tpu", items);
        } finally {
            slots.release();
        }
    }

    /** Пиковая нагрузка аудитории: лишние запросы ждут место, а не получают 429 сразу; ждём меньше таймаута Caddy. */
    private boolean acquire() {
        try {
            return slots.tryAcquire(queueTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AcademicSession.Failure(HttpStatus.SERVICE_UNAVAILABLE, "academic_unavailable");
        }
    }

    private JsonNode fetchResource(String resource, String token, JsonNode profile, LocalDate requestedWeek) {
        if ("schedule".equals(resource)) {
            String path = contract.schedulePath() != null ? contract.schedulePath() : PATHS.get("schedule");
            LocalDate monday = requestedWeek != null ? requestedWeek
                    : LocalDate.now(clock).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            var parameters = requestedWeek == null && !SCHEDULE_LIST_PATH.equals(path)
                    ? Map.<String, String>of() : schedule(profile, monday);
            if (SCHEDULE_LIST_PATH.equals(path) && !parameters.containsKey("sig")) {
                throw AcademicJsonTransport.unavailable();
            }
            String filter = parameters.get("request");
            if (filter == null || filter.isBlank()) {
                return contract.items("schedule", get(path, token, parameters));
            }
            String cacheKey = path + '|' + parameters.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .map(entry -> entry.getKey() + '=' + entry.getValue())
                    .collect(Collectors.joining("&"));
            return scheduleCache.get(cacheKey, ignored -> contract.items("schedule", get(path, token, parameters)));
        }
        String studentId;
        String semester;
        JsonNode studySource;
        if (contract.studyInfoPath() != null) {
            JsonNode studyInfo = get(contract.studyInfoPath(), token, Map.of());
            studySource = studyInfo;
            studentId = contract.optionalProfileValue(studyInfo, "studentId");
            semester = contract.optionalProfileValue(studyInfo, "semester");
            if (studentId == null || semester == null) {
                return JsonNodeFactory.instance.arrayNode();
            }
        } else {
            studySource = profile;
            studentId = contract.profileValue(profile, "studentId");
            semester = contract.profileValue(profile, "semester");
        }
        var parameters = Map.of("student_id", positiveId(studentId), "semester", positiveId(semester));
        String planId = contract.planId(studySource);
        Map<String, String> kinds = ("grades".equals(resource) || "absences".equals(resource)) && planId != null
                ? planKinds(planId) : Map.of();
        return contract.items(resource, get(PATHS.get(resource), token, parameters), kinds, semester);
    }

    private Map<String, String> schedule(JsonNode profile, LocalDate monday) {
        var values = new HashMap<String, String>();
        values.put("date_start", monday + " 00:00:00");
        values.put("date_end", monday.plusDays(6) + " 23:59:59");
        String request = contract.scheduleRequest(profile);
        if (request != null) {
            values.put("request", request);
            values.put("sig", signature(values, signingKey));
        }
        return values;
    }

    private Map<String, String> planKinds(String planId) {
        String id;
        try {
            id = positiveId(planId);
        } catch (AcademicSession.Failure failure) {
            return Map.of();
        }
        // Один разбор плана на всех: 100 студентов одной группы не должны одновременно скачивать один и тот же план.
        var cached = planCache.get(id, key -> {
            try {
                var plan = transport.request(URI.create(STUDY_PLAN_BASE + key), "GET", Map.of());
                return TpuStudyPlan.parse(plan);
            } catch (RuntimeException failure) {
                return null;
            }
        });
        return cached != null ? cached : Map.of();
    }

    private static LocalDate requestedWeek(HttpServletRequest request, String resource) {
        var parameters = request.getParameterMap();
        if (parameters.isEmpty()) return null;
        if (!"schedule".equals(resource) || parameters.size() != 1) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
        String[] values = parameters.get("date");
        if (values == null || values.length != 1) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
        try {
            LocalDate date = LocalDate.parse(values[0].strip());
            if (date.getYear() < 2000 || date.getYear() > 2100) {
                throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
            }
            return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        } catch (DateTimeParseException failure) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
    }

    private JsonNode get(String path, String token, Map<String, String> parameters) {
        var query = new TreeMap<>(parameters);
        query.put("apiKey", appKey);
        query.put("access_token", token);
        String encoded = query.entrySet().stream()
                .map(entry -> URLEncoder.encode(entry.getKey(), UTF_8) + '=' + URLEncoder.encode(entry.getValue(), UTF_8))
                .collect(Collectors.joining("&"));
        return transport.request(URI.create(BASE + path + '?' + encoded), "GET", Map.of());
    }

    private static String positiveId(String value) {
        if (!value.matches("[1-9][0-9]{0,17}")) throw AcademicJsonTransport.unavailable();
        return value;
    }

    static String signature(Map<String, String> fields, String secret) {
        var payload = new StringBuilder();
        new TreeMap<>(fields).forEach((name, value) -> payload.append(name).append('=').append(value));
        payload.append(secret);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(payload.toString().getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("Алгоритм sig API ТПУ недоступен");
        }
    }
}
