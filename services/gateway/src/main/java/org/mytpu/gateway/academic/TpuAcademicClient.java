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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import org.mytpu.gateway.runtime.ClientRateLimit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Component
@Profile("academic-live & !academic-mock")
class TpuAcademicClient {
    private static final Logger log = LoggerFactory.getLogger(TpuAcademicClient.class);
    private static final String BASE = "https://api.tpu.ru/v2";
    private static final String SCHEDULE_LIST_PATH = "/client/rasp/event/list";
    private static final String DISCIPLINES_PATH = "/client/deaneries/grades/get-disciplines";
    private static final String DISCIPLINE_DETAIL_PATH = "/client/deaneries/grades/get-discipline-detail";
    private static final String STUDY_PLAN_BASE = "https://up.tpu.ru/up-viewer/ru/rs/up/UPContentBySemestr/";
    private static final Duration PLAN_FAILURE_TTL = Duration.ofMinutes(5);
    private static final Duration REQUEST_DEADLINE = Duration.ofSeconds(12);
    private static final Map<String, String> PATHS = Map.of(
            "grades", "/client/student/attestation/journals",
            "attendance", "/client/student/attestation/absence",
            "absences", "/client/student/attestation/absence",
            "schedule", "/client/rasp/event/list");
    private final String appKey;
    private final String signingKey;
    private final String identityKey;
    private final URI identityEndpoint;
    private final TpuAcademicContract contract;
    private final AcademicJsonTransport transport;
    private final ClientRateLimit limits;
    private final Semaphore slots;
    private final Duration queueTimeout;
    private final Duration planTimeout;
    private final int appCallsPerMinute;
    private final Clock clock = Clock.system(ZoneId.of("Asia/Tomsk"));
    private final Cache<String, Map<String, String>> planCache = Caffeine.newBuilder()
            .maximumSize(256).expireAfterWrite(Duration.ofDays(10)).build();
    /** Неудачная загрузка плана не должна повторяться на каждом запросе оценок и добавлять ожидание. */
    private final Cache<String, Boolean> planFailures = Caffeine.newBuilder()
            .maximumSize(256).expireAfterWrite(PLAN_FAILURE_TTL).build();
    private final ExecutorService planLoader = Executors.newVirtualThreadPerTaskExecutor();
    /** Расписание группы одинаково для всех её студентов: короткий кэш снимает дубли при открытии у всей аудитории. */
    private final Cache<String, JsonNode> scheduleCache = Caffeine.newBuilder()
            .maximumSize(256).expireAfterWrite(Duration.ofSeconds(30)).build();
    private static final int DISCIPLINE_PARALLELISM = 6;
    /** Детали дисциплины кэшируем на минуту, чтобы повторное открытие «Учёбы» не ходило в api.tpu.ru. */
    private final Cache<String, JsonNode> disciplineCache = Caffeine.newBuilder()
            .maximumSize(512).expireAfterWrite(Duration.ofSeconds(60)).build();

    record DisciplineAnswer(String source, JsonNode item) { }

    private record DisciplineQuery(String disciplineId, String assessmentTypeId, String studyId) { }

    private record AcademicIdentity(String owner, String token, JsonNode profile) { }

    TpuAcademicClient(String identityUrl,
                      String identityKey, String appKey, String signingKey, String contract, JsonMapper json,
                      AcademicJsonTransport transport, ClientRateLimit limits) {
        this(identityUrl, identityKey, appKey, signingKey, contract, json, transport, limits, 32,
                8000, 3000, 8000);
    }

    TpuAcademicClient(String identityUrl,
                      String identityKey, String appKey, String signingKey, String contract, JsonMapper json,
                      AcademicJsonTransport transport, ClientRateLimit limits,
                      int maxConcurrent, long queueWaitMs, int appCallsPerMinute) {
        this(identityUrl, identityKey, appKey, signingKey, contract, json, transport, limits, maxConcurrent,
                queueWaitMs, appCallsPerMinute, 8000);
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
                      @Value("${mytpu.gateway.academic.app-calls-per-minute:3000}") int appCallsPerMinute,
                      @Value("${mytpu.gateway.academic.plan-timeout-ms:8000}") long planTimeoutMs) {
        URI identity = URI.create(identityUrl);
        if (!"https".equals(identity.getScheme()) || identity.getHost() == null || identity.getRawUserInfo() != null
                || identity.getRawQuery() != null || identity.getRawFragment() != null
                || !identityKey.matches("[A-Za-z0-9_-]{43}") || appKey.isBlank() || signingKey.isBlank()) {
            throw new IllegalStateException("Для academic-live нужны HTTPS identity и секреты учебного API");
        }
        if (maxConcurrent <= 0 || queueWaitMs < 0 || appCallsPerMinute <= 0 || planTimeoutMs <= 0) {
            throw new IllegalStateException("Некорректные лимиты учебного API");
        }
        this.identityEndpoint = identity.resolve("/internal/academic/credentials");
        this.identityKey = identityKey;
        this.appKey = appKey;
        this.signingKey = signingKey;
        this.contract = new TpuAcademicContract(contract, json);
        this.transport = transport;
        this.limits = limits;
        this.slots = new Semaphore(maxConcurrent, true);
        this.queueTimeout = Duration.ofMillis(queueWaitMs);
        this.planTimeout = Duration.ofMillis(planTimeoutMs);
        this.appCallsPerMinute = appCallsPerMinute;
    }

    @PreDestroy
    void stopPlanLoader() {
        planLoader.shutdownNow();
    }

    AcademicMockData.Answer read(HttpServletRequest request, String resource, String application) {
        if ("disciplines".equals(resource)) {
            return readDisciplines(request, application);
        }
        if ("studies".equals(resource)) {
            return readStudies(request, application);
        }
        String path = PATHS.get(resource);
        if (path == null) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
        long deadline = System.nanoTime() + REQUEST_DEADLINE.toNanos();
        LocalDate requestedWeek = requestedWeek(request, resource);
        if (!acquire(deadline)) {
            throw new AcademicSession.Failure(HttpStatus.TOO_MANY_REQUESTS, "rate_limited");
        }
        try {
            AcademicIdentity identity = authenticate(request, application, deadline);
            JsonNode items = fetchResource(resource, identity.owner(), identity.token(), identity.profile(),
                    requestedWeek, deadline);
            return new AcademicMockData.Answer("tpu", items);
        } finally {
            slots.release();
        }
    }

    /** Список записей обучения пользователя: по ним веб строит переключатель групп. */
    AcademicMockData.Answer readStudies(HttpServletRequest request, String application) {
        if (!request.getParameterMap().isEmpty()) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
        long deadline = System.nanoTime() + REQUEST_DEADLINE.toNanos();
        if (!acquire(deadline)) {
            throw new AcademicSession.Failure(HttpStatus.TOO_MANY_REQUESTS, "rate_limited");
        }
        try {
            AcademicIdentity identity = authenticate(request, application, deadline);
            ArrayNode items = JsonNodeFactory.instance.arrayNode();
            for (var study : studies(identity.token(), identity.profile(), deadline)) {
                if (study.groupId() == null) continue;
                ObjectNode row = JsonNodeFactory.instance.objectNode();
                row.put("studyId", Long.parseLong(study.studentId()));
                row.put("groupTitle", study.title() != null ? study.title() : study.groupId());
                row.put("semester", Long.parseLong(study.semester()));
                row.put("current", study.current());
                items.add(row);
            }
            return new AcademicMockData.Answer("tpu", items);
        } finally {
            slots.release();
        }
    }

    /** Дисциплины выбранной записи обучения; без studyId — текущей. */
    AcademicMockData.Answer readDisciplines(HttpServletRequest request, String application) {
        String requestedStudy = requestedStudyId(request);
        long deadline = System.nanoTime() + REQUEST_DEADLINE.toNanos();
        if (!acquire(deadline)) {
            throw new AcademicSession.Failure(HttpStatus.TOO_MANY_REQUESTS, "rate_limited");
        }
        try {
            AcademicIdentity identity = authenticate(request, application, deadline);
            TpuAcademicContract.Study study = selectedStudy(
                    studies(identity.token(), identity.profile(), deadline), requestedStudy);
            if (study == null || study.groupId() == null) {
                return new AcademicMockData.Answer("tpu", JsonNodeFactory.instance.arrayNode());
            }
            String studentId = positiveId("student_id", study.studentId());
            String groupId = positiveId("group_id", study.groupId());
            String semester = positiveId("semester", study.semester());
            var params = Map.of(
                    "student_id", studentId,
                    "semestr", semester,
                    "group_id", groupId);
            ArrayNode list = TpuDisciplineMapper.disciplines(get(DISCIPLINES_PATH, identity.token(), params, deadline));
            attachDisciplineDetails(list, identity.owner(), identity.token(), studentId, groupId, semester, deadline);
            return new AcademicMockData.Answer("tpu", list);
        } finally {
            slots.release();
        }
    }

    DisciplineAnswer readDiscipline(HttpServletRequest request, String application) {
        long deadline = System.nanoTime() + REQUEST_DEADLINE.toNanos();
        DisciplineQuery query = requestedDiscipline(request);
        if (!acquire(deadline)) {
            throw new AcademicSession.Failure(HttpStatus.TOO_MANY_REQUESTS, "rate_limited");
        }
        try {
            AcademicIdentity identity = authenticate(request, application, deadline);
            TpuAcademicContract.Study study = selectedStudy(
                    studies(identity.token(), identity.profile(), deadline), query.studyId());
            if (study == null || study.groupId() == null) {
                throw AcademicJsonTransport.unavailable();
            }
            String studentId = positiveId("student_id", study.studentId());
            String groupId = positiveId("group_id", study.groupId());
            String semester = positiveId("semester", study.semester());
            JsonNode detail = loadDisciplineDetail(identity.owner(), identity.token(), studentId, groupId, semester,
                    query.disciplineId(), query.assessmentTypeId(), deadline);
            return new DisciplineAnswer("tpu", detail);
        } finally {
            slots.release();
        }
    }

    private JsonNode loadDisciplineDetail(String owner, String token, String studentId, String groupId,
                                          String semester, String disciplineId, String assessmentTypeId,
                                          long deadline) {
        String cacheKey = owner + ':' + studentId + ':' + groupId + ':' + semester
                + ':' + disciplineId + ':' + assessmentTypeId;
        JsonNode cached = disciplineCache.getIfPresent(cacheKey);
        if (cached != null) {
            return cached;
        }
        var params = Map.of(
                "student_id", studentId,
                "semestr", semester,
                "group_id", groupId,
                "assessment_type_id", assessmentTypeId,
                "discipline_id", disciplineId);
        JsonNode mapped = TpuDisciplineMapper.detail(get(DISCIPLINE_DETAIL_PATH, token, params, deadline));
        disciplineCache.put(cacheKey, mapped);
        return mapped;
    }

    private void attachDisciplineDetails(ArrayNode list, String owner, String token, String studentId,
                                         String groupId, String semester, long deadline) {
        if (list.isEmpty()) {
            return;
        }
        Semaphore fanOut = new Semaphore(DISCIPLINE_PARALLELISM);
        List<Future<JsonNode>> futures = new ArrayList<>(list.size());
        for (JsonNode node : list) {
            String disciplineId = Integer.toString(node.path("disciplineId").asInt());
            String assessmentTypeId = Integer.toString(node.path("assessmentTypeId").asInt());
            futures.add(planLoader.submit(() -> {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    return null;
                }
                boolean acquired = false;
                try {
                    acquired = fanOut.tryAcquire(remaining, TimeUnit.NANOSECONDS);
                    if (!acquired) {
                        return null;
                    }
                    return loadDisciplineDetail(owner, token, studentId, groupId, semester,
                            disciplineId, assessmentTypeId, deadline);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return null;
                } catch (RuntimeException failure) {
                    log.warn("Детали дисциплины {} не загружены: {}", disciplineId, failure.getClass().getSimpleName());
                    return null;
                } finally {
                    if (acquired) {
                        fanOut.release();
                    }
                }
            }));
        }
        for (int i = 0; i < list.size(); i++) {
            Future<JsonNode> future = futures.get(i);
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                future.cancel(true);
                continue;
            }
            try {
                JsonNode detail = future.get(remaining, TimeUnit.NANOSECONDS);
                if (detail != null && list.get(i) instanceof ObjectNode row) {
                    row.set("detail", detail);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                future.cancel(true);
                return;
            } catch (ExecutionException | TimeoutException | CancellationException ignored) {
                future.cancel(true);
            }
        }
    }

    private AcademicIdentity authenticate(HttpServletRequest request, String application, long deadline) {
        var headers = new HashMap<>(AcademicSession.sessionHeaders(request));
        headers.put("X-MyTPU-Academic-Key", identityKey);
        headers.put("X-MyTPU-Application", application);
        var credentials = transport.request(identityEndpoint, "POST", headers,
                callTimeout(deadline, AcademicJsonTransport.DEFAULT_TIMEOUT));
        String owner = credentials.path("ownerId").asText("");
        String token = credentials.path("accessToken").asText("");
        if (owner.isBlank() || token.isBlank() || token.length() > 4096) throw AcademicJsonTransport.unavailable();
        if (owner.length() > 128 || !limits.allow("academic-user:" + application + ':' + owner)
                || !limits.allow("academic-app:" + application, appCallsPerMinute)) {
            throw new AcademicSession.Failure(HttpStatus.TOO_MANY_REQUESTS, "rate_limited");
        }
        JsonNode profile = get("/auth/user", token, Map.of(), deadline);
        if (!owner.equals(contract.profileValue(profile, "ownerId"))) {
            throw new AcademicSession.Failure(HttpStatus.FORBIDDEN, "academic_access_denied");
        }
        return new AcademicIdentity(owner, token, profile);
    }

    private List<TpuAcademicContract.Study> studies(String token, JsonNode profile, long deadline) {
        if (contract.studyInfoPath() != null) {
            return contract.studies(get(contract.studyInfoPath(), token, Map.of(), deadline));
        }
        return contract.studies(profile);
    }

    /** Без выбора — текущая запись; суффиксы {@code studentId} проверяются по списку пользователя. */
    private static TpuAcademicContract.Study selectedStudy(List<TpuAcademicContract.Study> studies,
                                                           String requestedStudentId) {
        if (requestedStudentId == null) {
            for (var study : studies) {
                if (study.current()) return study;
            }
            return studies.isEmpty() ? null : studies.get(0);
        }
        for (var study : studies) {
            if (requestedStudentId.equals(study.studentId())) return study;
        }
        throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
    }

    /** Пиковая нагрузка аудитории: лишние запросы ждут место, а не получают 429 сразу; ждём меньше таймаута Caddy. */
    private boolean acquire(long deadline) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) return false;
        long wait = Math.min(remaining, queueTimeout.toNanos());
        try {
            return slots.tryAcquire(wait, TimeUnit.NANOSECONDS);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AcademicSession.Failure(HttpStatus.SERVICE_UNAVAILABLE, "academic_unavailable");
        }
    }

    /** Один запрос расписания; при request/sig (список группы) — короткий кэш на всю группу. */
    private JsonNode fetchSchedule(String path, String token, Map<String, String> parameters, long deadline) {
        return fetchSchedule(path, token, parameters, deadline, response -> contract.items("schedule", response));
    }

    private JsonNode fetchSchedule(String path, String token, Map<String, String> parameters, long deadline,
                                   Function<JsonNode, JsonNode> parse) {
        String filter = parameters.get("request");
        if (filter == null || filter.isBlank()) {
            return parse.apply(get(path, token, parameters, deadline));
        }
        String cacheKey = path + '|' + parameters.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> entry.getKey() + '=' + entry.getValue())
                .collect(Collectors.joining("&"));
        return scheduleCache.get(cacheKey,
                ignored -> parse.apply(get(path, token, parameters, deadline)));
    }

    /** Запасной путь расписания выбранной недели: /client/rasp/event/list + request/sig. */
    private JsonNode fallbackScheduleList(String token, JsonNode profile, LocalDate monday, String request,
                                          long deadline) {
        var listParameters = schedule(profile, monday, request);
        if (!listParameters.containsKey("sig")) {
            return null;
        }
        try {
            return fetchSchedule(SCHEDULE_LIST_PATH, token, listParameters, deadline,
                    contract::scheduleListItems);
        } catch (RuntimeException failure) {
            log.warn("Расписание: запасной не загружен: {}", failure.getClass().getSimpleName());
            return null;
        }
    }

    /** Есть ли в сырой выдаче хотя бы одно событие недели monday..monday+6 (до проекции, где даты теряются). */
    private static boolean scheduleMatchesWeek(JsonNode items, LocalDate monday) {
        LocalDate end = monday.plusDays(6);
        for (JsonNode item : items) {
            try {
                LocalDate date = java.time.LocalDateTime.parse(item.path("start").asText().replace(' ', 'T')).toLocalDate();
                if (!date.isBefore(monday) && !date.isAfter(end)) {
                    return true;
                }
            } catch (RuntimeException ignored) {
                // строка без даты не должна ломать проверку — идём дальше
            }
        }
        return false;
    }

    private JsonNode fetchResource(String resource, String owner, String token, JsonNode profile,
                                   LocalDate requestedWeek, long deadline) {
        if ("schedule".equals(resource)) {
            String path = contract.schedulePath() != null ? contract.schedulePath() : PATHS.get("schedule");
            LocalDate monday = requestedWeek != null ? requestedWeek
                    : LocalDate.now(clock).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            var parameters = requestedWeek == null && !SCHEDULE_LIST_PATH.equals(path)
                    ? Map.<String, String>of()
                    : SCHEDULE_LIST_PATH.equals(path) ? schedule(profile, monday) : scheduleDates(monday);
            if (SCHEDULE_LIST_PATH.equals(path) && !parameters.containsKey("sig")) {
                log.warn("Расписание: {} требует request/sig, но scheduleRequest в контракте не задан", path);
                throw AcademicJsonTransport.unavailable();
            }
            JsonNode items;
            if (!SCHEDULE_LIST_PATH.equals(path) && requestedWeek != null) {
                JsonNode response = get(path, token, parameters, deadline);
                // Живой /rasp/event на даты не всегда отвечает: события другой недели или пусто.
                // Если в контракте есть scheduleRequest, один раз пробуем /client/rasp/event/list (request+sig).
                JsonNode liveItems = contract.scheduleItems(response);
                if (!scheduleMatchesWeek(liveItems, monday)) {
                    String group = liveItems.isEmpty() ? null : scheduleRequest(profile, liveItems, token, deadline);
                    JsonNode fallback = fallbackScheduleList(token, profile, monday, group, deadline);
                    if (fallback != null) {
                        log.warn("Расписание: {} не учёл неделю, использован {}", path, SCHEDULE_LIST_PATH);
                        return fallback;
                    }
                    // Пустой список и чужая неделя — разные вещи: чужую неделю не отдаём молча.
                    if (!liveItems.isEmpty()) {
                        log.warn("Расписание: {} вернул чужую неделю, запасной путь недоступен", path);
                        throw AcademicJsonTransport.unavailable();
                    }
                }
                items = contract.items("schedule", response);
            } else {
                items = fetchSchedule(path, token, parameters, deadline);
            }
            return items;
        }
        TpuAcademicContract.Study current = selectedStudy(studies(token, profile, deadline), null);
        if (current == null || current.studentId() == null || current.semester() == null) {
            return JsonNodeFactory.instance.arrayNode();
        }
        String studentId = current.studentId();
        String semester = current.semester();
        var parameters = Map.of("student_id", positiveId("student_id", studentId),
                "semester", positiveId("semester", semester));
        String planId = current.planId();
        // План отвечает ~4 с; грузим его параллельно с ведомостью, чтобы не складывать задержки.
        PlanCancellation planCancellation = new PlanCancellation();
        Future<Map<String, String>> kinds = ("grades".equals(resource) || "absences".equals(resource))
                && planId != null ? planLoader.submit(() -> planKinds(planId, deadline, planCancellation)) : null;
        try {
            JsonNode response = get(PATHS.get(resource), token, parameters, deadline);
            return contract.items(resource, response,
                    kinds != null ? awaitPlan(kinds, deadline, planCancellation) : Map.of(), semester);
        } finally {
            if (kinds != null && !kinds.isDone()) {
                planCancellation.cancelled = true;
                kinds.cancel(true);
            }
        }
    }

    private static Map<String, String> awaitPlan(Future<Map<String, String>> kinds, long deadline,
                                                 PlanCancellation cancellation) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
            cancellation.cancelled = true;
            kinds.cancel(true);
            return Map.of();
        }
        try {
            return kinds.get(remaining, TimeUnit.NANOSECONDS);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            cancellation.cancelled = true;
            kinds.cancel(true);
            throw AcademicJsonTransport.unavailable();
        } catch (ExecutionException failure) {
            return Map.of();
        } catch (TimeoutException failure) {
            cancellation.cancelled = true;
            kinds.cancel(true);
            return Map.of();
        }
    }

    private Map<String, String> schedule(JsonNode profile, LocalDate monday) {
        return schedule(profile, monday, null);
    }

    private Map<String, String> schedule(JsonNode profile, LocalDate monday, String fallbackRequest) {
        var values = scheduleDates(monday);
        String request = contract.scheduleRequest(profile);
        if (request == null) request = fallbackRequest;
        if (request != null) {
            values.put("request", request);
            values.put("sig", signature(values, signingKey));
        }
        return values;
    }

    /** Группа для запасного списка: в /auth/user её нет; берём название своей группы из info-study. */
    private String scheduleRequest(JsonNode profile, JsonNode liveItems, String token, long deadline) {
        String configured = contract.scheduleRequest(profile);
        if (configured != null) return configured;
        List<TpuAcademicContract.Study> studies = studies(token, profile, deadline);
        // Преподавателю группу не подставляем: его расписание не равно расписанию группы из события.
        if (studies.isEmpty()) return null;
        String title = selectedStudy(studies, null).title();
        if (title != null) return title;
        // Если в info-study названия нет — первая группа из событий (старое поведение).
        for (JsonNode item : liveItems) {
            for (JsonNode group : item.path("gruppa")) {
                String eventTitle = group.path("title").asText("").strip();
                if (!eventTitle.isBlank() && eventTitle.length() <= 128) return eventTitle;
            }
        }
        return null;
    }

    /** Диапазон выбранной недели для /rasp/event: без request/sig — их понимает только список. */
    private static Map<String, String> scheduleDates(LocalDate monday) {
        var values = new HashMap<String, String>();
        values.put("date_start", monday + " 00:00:00");
        values.put("date_end", monday.plusDays(6) + " 23:59:59");
        return values;
    }

    private Map<String, String> planKinds(String planId, long deadline, PlanCancellation cancellation) {
        String id;
        try {
            id = positiveId("plan_id", planId);
        } catch (AcademicSession.Failure failure) {
            return Map.of();
        }
        var cached = planCache.getIfPresent(id);
        if (cached != null) return cached;
        if (planFailures.getIfPresent(id) != null) return Map.of();
        // Один разбор плана на всех: 100 студентов одной группы не должны одновременно скачивать один и тот же план.
        var loaded = planCache.get(id, key -> {
            try {
                var plan = transport.request(URI.create(STUDY_PLAN_BASE + key), "GET", Map.of(),
                        callTimeout(deadline, planTimeout));
                return TpuStudyPlan.parse(plan);
            } catch (CancellationException cancelled) {
                throw cancelled;
            } catch (RuntimeException failure) {
                boolean cancelled = cancellation.cancelled || Thread.currentThread().isInterrupted()
                        || System.nanoTime() >= deadline;
                if (!cancelled) planFailures.put(key, Boolean.TRUE);
                log.warn("Учебный план {} не загружен: {}",
                        key, failure instanceof AcademicSession.Failure guarded
                                ? guarded.getMessage() : failure.getClass().getSimpleName());
                return null;
            }
        });
        return loaded != null ? loaded : Map.of();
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

    private static DisciplineQuery requestedDiscipline(HttpServletRequest request) {
        var parameters = request.getParameterMap();
        if (parameters.size() < 2 || parameters.size() > 3
                || !parameters.containsKey("disciplineId") || !parameters.containsKey("assessmentTypeId")) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
        String[] disciplineValues = parameters.get("disciplineId");
        String[] typeValues = parameters.get("assessmentTypeId");
        if (disciplineValues == null || disciplineValues.length != 1
                || typeValues == null || typeValues.length != 1) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
        String disciplineId = disciplineValues[0].strip();
        String assessmentTypeId = typeValues[0].strip();
        if (!disciplineId.matches("[1-9][0-9]{0,17}") || !assessmentTypeId.matches("[1-9][0-9]{0,17}")) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
        return new DisciplineQuery(disciplineId, assessmentTypeId, studyIdParameter(parameters));
    }

    /** Необязательный studyId: только один положительный идентификатор, остальные параметры запрещены. */
    private static String requestedStudyId(HttpServletRequest request) {
        var parameters = request.getParameterMap();
        if (parameters.isEmpty()) return null;
        if (parameters.size() != 1 || !parameters.containsKey("studyId")) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
        return studyIdParameter(parameters);
    }

    private static String studyIdParameter(Map<String, String[]> parameters) {
        if (!parameters.containsKey("studyId")) return null;
        String[] values = parameters.get("studyId");
        if (values == null || values.length != 1 || !values[0].matches("[1-9][0-9]{0,17}")) {
            throw new AcademicSession.Failure(HttpStatus.BAD_REQUEST, "invalid_arguments");
        }
        return values[0].strip();
    }

    private JsonNode get(String path, String token, Map<String, String> parameters, long deadline) {
        var query = new TreeMap<>(parameters);
        query.put("apiKey", appKey);
        query.put("access_token", token);
        String encoded = query.entrySet().stream()
                .map(entry -> URLEncoder.encode(entry.getKey(), UTF_8) + '=' + URLEncoder.encode(entry.getValue(), UTF_8))
                .collect(Collectors.joining("&"));
        return transport.request(URI.create(BASE + path + '?' + encoded), "GET", Map.of(),
                callTimeout(deadline, AcademicJsonTransport.DEFAULT_TIMEOUT));
    }

    private static Duration callTimeout(long deadline, Duration cap) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
            throw new AcademicSession.Failure(HttpStatus.GATEWAY_TIMEOUT, "academic_timeout");
        }
        Duration left = Duration.ofNanos(remaining);
        return left.compareTo(cap) > 0 ? cap : left;
    }

    private static String positiveId(String field, String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,17}")) {
            log.warn("Учебный API: поле {} имеет недопустимый идентификатор", field);
            throw AcademicJsonTransport.unavailable();
        }
        return value;
    }

    private static final class PlanCancellation {
        private volatile boolean cancelled;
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
