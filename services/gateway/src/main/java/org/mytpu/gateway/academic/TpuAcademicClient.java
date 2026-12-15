package org.mytpu.gateway.academic;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.net.URI;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;
import org.mytpu.gateway.runtime.ClientRateLimit;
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
    private final Clock clock = Clock.system(ZoneId.of("Asia/Tomsk"));

    TpuAcademicClient(@Value("${GATEWAY_IDENTITY_URL:}") String identityUrl,
                      @Value("${academic_identity_key:}") String identityKey,
                      @Value("${tpu_academic_api_key:}") String appKey,
                      @Value("${tpu_academic_signing_key:}") String signingKey,
                      @Value("${tpu_academic_contract:${TPU_ACADEMIC_CONTRACT:}}") String contract, JsonMapper json,
                      AcademicJsonTransport transport, ClientRateLimit limits) {
        URI identity = URI.create(identityUrl);
        if (!"https".equals(identity.getScheme()) || identity.getHost() == null || identity.getRawUserInfo() != null
                || identity.getRawQuery() != null || identity.getRawFragment() != null
                || !identityKey.matches("[A-Za-z0-9_-]{43}") || appKey.isBlank() || signingKey.isBlank()) {
            throw new IllegalStateException("Для academic-live нужны HTTPS identity и секреты учебного API");
        }
        this.identityEndpoint = identity.resolve("/internal/academic/credentials");
        this.identitySessionEndpoint = identity.resolve("/api/auth/session");
        this.identityKey = identityKey;
        this.appKey = appKey;
        this.signingKey = signingKey;
        this.contract = new TpuAcademicContract(contract, json);
        this.transport = transport;
        this.limits = limits;
    }

    AcademicMockData.Answer read(HttpServletRequest request, String resource, String application) {
        String path = PATHS.get(resource);
        if (path == null || request.getQueryString() != null) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
        var headers = new HashMap<>(AcademicSession.sessionHeaders(request));
        headers.put("X-MyTPU-Academic-Key", identityKey);
        headers.put("X-MyTPU-Application", application);
        var credentials = transport.request(identityEndpoint, "POST", headers);
        String owner = credentials.path("ownerId").asText("");
        String token = credentials.path("accessToken").asText("");
        if (owner.isBlank() || token.isBlank() || token.length() > 4096) throw AcademicJsonTransport.unavailable();
        if (owner.length() > 128 || !limits.allow("academic-user:" + application + ':' + owner)
                || !limits.allow("academic-app:" + application)) {
            throw new AcademicSession.Failure(HttpStatus.TOO_MANY_REQUESTS, "rate_limited");
        }

        JsonNode profile = get("/auth/user", token, Map.of());
        if (!owner.equals(contract.profileValue(profile, "ownerId"))) {
            throw new AcademicSession.Failure(HttpStatus.FORBIDDEN, "academic_access_denied");
        }
        JsonNode items = fetchResource(resource, token, profile);
        var active = transport.request(identitySessionEndpoint, "GET", AcademicSession.sessionHeaders(request));
        if (!owner.equals(active.path("id").asText(null)) || !application.equals(active.path("applicationId").asText(null))) {
            throw new AcademicSession.Failure(HttpStatus.FORBIDDEN, "academic_access_denied");
        }
        return new AcademicMockData.Answer("tpu", items);
    }

    private JsonNode fetchResource(String resource, String token, JsonNode profile) {
        if ("schedule".equals(resource)) {
            if (contract.schedulePath() != null) {
                return contract.items("schedule", get(contract.schedulePath(), token, Map.of()));
            }
            return contract.items("schedule", get(PATHS.get("schedule"), token, schedule(profile)));
        }
        String studentId;
        String semester;
        if (contract.studyInfoPath() != null) {
            JsonNode studyInfo = get(contract.studyInfoPath(), token, Map.of());
            studentId = contract.optionalProfileValue(studyInfo, "studentId");
            semester = contract.optionalProfileValue(studyInfo, "semester");
            if (studentId == null || semester == null) {
                return JsonNodeFactory.instance.arrayNode();
            }
        } else {
            studentId = contract.profileValue(profile, "studentId");
            semester = contract.profileValue(profile, "semester");
        }
        var parameters = Map.of("student_id", positiveId(studentId), "semester", positiveId(semester));
        return contract.items(resource, get(PATHS.get(resource), token, parameters));
    }

    private Map<String, String> schedule(JsonNode profile) {
        LocalDate start = LocalDate.now(clock);
        var values = new HashMap<>(Map.of("date_start", start + " 00:00:00", "date_end",
                start.plusDays(6) + " 23:59:59", "request", contract.profileValue(profile, "scheduleRequest")));
        values.put("sig", signature(values, signingKey));
        return values;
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
