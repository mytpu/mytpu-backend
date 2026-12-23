package org.mytpu.gateway.academic;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.core.JsonPointer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

final class TpuAcademicContract {
    private static final List<String> SCHEDULE_FIELDS = List.of(
            "start", "end", "subject", "room", "building", "teacher", "kind");
    private static final Set<String> OPTIONAL_SCHEDULE_FIELDS = Set.of("building", "teacher", "kind");
    private static final Map<String, List<String>> FIELDS = Map.of(
            "grades", List.of("subject", "score", "maxScore"),
            "attendance", List.of("date", "subject", "status"),
            "absences", List.of("subject", "absence", "absenceAll"),
            "schedule", SCHEDULE_FIELDS);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private static final Pattern SAFE_PATH = Pattern.compile("^/[A-Za-z0-9/_-]+$");
    private static final int MAX_STUDIES = 50;

    private final JsonNode config;
    private final String studyInfoPath;
    private final String schedulePath;
    private final JsonPointer scheduleListItems;
    private final String gradesMode;
    private final String attendanceMode;
    private final String absencesMode;
    private final boolean optionalRoom;
    private final Map<String, Selector> scheduleSelectors;
    private final JsonPointer planIdPointer;
    private final JsonPointer groupIdPointer;
    private final JsonPointer groupTitlePointer;
    private final JsonPointer studiesPointer;
    private final JsonPointer studyStudentIdPointer;
    private final JsonPointer studySemesterPointer;
    private final JsonPointer studyGroupIdPointer;
    private final JsonPointer studyGroupTitlePointer;
    private final JsonPointer studyPlanIdPointer;

    private record Selector(JsonPointer pointer, List<String> segments) {
        boolean wildcard() {
            return segments != null;
        }
    }

    /** Одна запись обучения из {@code info-study} с нормализованными селекторами контракта. */
    record Study(String studentId, String groupId, String semester, String title, String planId, boolean current) { }

    TpuAcademicContract(String config, JsonMapper json) {
        try {
            this.config = json.readTree(config);
            if (this.config == null || !this.config.isObject()) {
                throw new IllegalArgumentException("Ожидается объект учебного контракта");
            }
            var profile = this.config.path("profile");
            this.studyInfoPath = optionalPath(profile, "studyInfoPath");
            pointer(profile, "ownerId");
            var studentIdPointer = pointer(profile, "studentId");
            var semesterPointer = pointer(profile, "semester");

            var scheduleSection = this.config.path("schedule");
            this.schedulePath = optionalPath(scheduleSection, "path");
            this.optionalRoom = scheduleSection.path("optionalRoom").asBoolean(false);
            if (this.schedulePath == null) {
                pointer(profile, "scheduleRequest");
            } else {
                optionalPointer(profile, "scheduleRequest");
            }
            var configuredPlanId = optionalPointer(profile, "planId");
            this.planIdPointer = configuredPlanId != null
                    ? configuredPlanId : JsonPointer.compile("/data/studies/0/gruppa/plan_id");
            var configuredGroupId = optionalPointer(profile, "groupId");
            this.groupIdPointer = configuredGroupId != null
                    ? configuredGroupId : JsonPointer.compile("/data/studies/0/gruppa/id");
            var configuredGroupTitle = optionalPointer(profile, "groupTitle");
            this.groupTitlePointer = configuredGroupTitle != null
                    ? configuredGroupTitle : JsonPointer.compile("/data/studies/0/gruppa/title");
            var configuredStudies = optionalPointer(profile, "studies");
            var studiesArray = configuredStudies != null ? configuredStudies : studiesArray(studentIdPointer);
            this.studiesPointer = studiesArray;
            this.studyStudentIdPointer = studiesArray == null
                    ? null : relativeStudy(studentIdPointer, studiesArray, "/id");
            this.studySemesterPointer = studiesArray == null
                    ? null : relativeStudy(semesterPointer, studiesArray, "/study/current/semester");
            this.studyGroupIdPointer = studiesArray == null
                    ? null : relativeStudy(groupIdPointer, studiesArray, "/gruppa/id");
            this.studyGroupTitlePointer = studiesArray == null
                    ? null : relativeStudy(groupTitlePointer, studiesArray, "/gruppa/title");
            this.studyPlanIdPointer = studiesArray == null
                    ? null : relativeStudy(planIdPointer, studiesArray, "/gruppa/plan_id");
            pointer(scheduleSection, "items");
            var configuredListItems = optionalPointer(scheduleSection, "listItems");
            this.scheduleListItems = configuredListItems != null
                    ? configuredListItems : JsonPointer.compile("/data");
            this.scheduleSelectors = scheduleSelectors(scheduleSection.path("fields"), schedulePath);

            var gradesSection = this.config.path("grades");
            this.gradesMode = mode(gradesSection, "fields", "tpu_checkpoints");
            pointer(gradesSection, "items");
            if ("tpu_checkpoints".equals(this.gradesMode)) {
                pointer(gradesSection.path("fields"), "subject");
                pointer(gradesSection, "checkpoints");
                pointer(gradesSection, "checkpointScore");
                pointer(gradesSection, "checkpointLimit");
            } else {
                FIELDS.get("grades").forEach(field -> pointer(gradesSection.path("fields"), field));
            }
            // Вид дисциплины («Зачёт», «Экзамен» и т. п.) необязателен: старые контракты без него валидны.
            optionalPointer(gradesSection.path("fields"), "kind");
            optionalPointer(gradesSection.path("fields"), "semester");

            var attendanceSection = this.config.path("attendance");
            this.attendanceMode = mode(attendanceSection, "fields", "empty");
            if ("fields".equals(this.attendanceMode)) {
                pointer(attendanceSection, "items");
                FIELDS.get("attendance").forEach(field -> pointer(attendanceSection.path("fields"), field));
            }

            var absencesSection = this.config.path("absences");
            boolean present = !absencesSection.isMissingNode() && !absencesSection.isNull();
            this.absencesMode = mode(absencesSection, present ? "fields" : "empty", "empty");
            if ("fields".equals(this.absencesMode)) {
                pointer(absencesSection, "items");
                FIELDS.get("absences").forEach(field -> pointer(absencesSection.path("fields"), field));
            }
        } catch (IllegalArgumentException | tools.jackson.core.JacksonException failure) {
            throw new IllegalStateException("Для academic-live требуется согласованный контракт TPU_ACADEMIC_CONTRACT");
        }
    }

    String studyInfoPath() {
        return studyInfoPath;
    }

    String schedulePath() {
        return schedulePath;
    }

    String profileValue(JsonNode profile, String field) {
        var value = profile.at(pointer(config.path("profile"), field));
        String text = value.isString() || value.isIntegralNumber() ? value.asText() : "";
        if (text.isBlank() || text.length() > 128) throw AcademicJsonTransport.unavailable();
        return text;
    }

    String optionalProfileValue(JsonNode source, String field) {
        var selector = optionalPointer(config.path("profile"), field);
        if (selector == null) return null;
        var value = source.at(selector);
        if (value.isMissingNode() || value.isNull()) return null;
        String text = value.isString() || value.isIntegralNumber() ? value.asText() : "";
        if (text.length() > 128) throw AcademicJsonTransport.unavailable();
        return text.isBlank() ? null : text;
    }

    String planId(JsonNode source) {
        var value = source.at(planIdPointer);
        if (value.isMissingNode() || value.isNull()) return null;
        String text = value.isString() || value.isIntegralNumber() ? value.asText() : "";
        if (text.length() > 128) throw AcademicJsonTransport.unavailable();
        return text.isBlank() ? null : text;
    }

    String groupId(JsonNode source) {
        var value = source.at(groupIdPointer);
        if (value.isMissingNode() || value.isNull()) return null;
        String text = value.isString() || value.isIntegralNumber() ? value.asText() : "";
        if (text.length() > 128) throw AcademicJsonTransport.unavailable();
        return text.isBlank() ? null : text;
    }

    String scheduleRequest(JsonNode profile) {
        return optionalProfileValue(profile, "scheduleRequest");
    }

    /** Название группы студента из info-study (например, 8К53Т) — фильтр request для расписания. */
    String groupTitle(JsonNode source) {
        var value = source.at(groupTitlePointer);
        if (value.isMissingNode() || value.isNull()) return null;
        String text = value.isString() || value.isIntegralNumber() ? value.asText() : "";
        if (text.length() > 128) throw AcademicJsonTransport.unavailable();
        return text.isBlank() ? null : text;
    }

    /**
     * Все записи обучения из {@code info-study}. Если массив недоступен или пуст, возвращаем одну запись
     * из прежних селекторов профиля — старые контракты и преподаватели без учебных записей не ломаются.
     */
    List<Study> studies(JsonNode studyInfo) {
        List<Study> parsed = new ArrayList<>();
        if (studiesPointer != null) {
            var array = studyInfo.at(studiesPointer);
            if (array.isArray() && !array.isEmpty() && array.size() <= MAX_STUDIES) {
                for (JsonNode item : array) {
                    Study study = study(item);
                    if (study != null) parsed.add(study);
                }
            }
        }
        if (parsed.isEmpty()) {
            Study single = legacyStudy(studyInfo);
            if (single != null) parsed.add(single);
        }
        if (parsed.isEmpty()) return List.of();
        int current = 0;
        for (int i = 1; i < parsed.size(); i++) {
            if (Long.parseLong(parsed.get(i).semester()) > Long.parseLong(parsed.get(current).semester())) {
                current = i;
            }
        }
        List<Study> marked = new ArrayList<>(parsed.size());
        for (int i = 0; i < parsed.size(); i++) {
            Study study = parsed.get(i);
            marked.add(new Study(study.studentId(), study.groupId(), study.semester(), study.title(),
                    study.planId(), i == current));
        }
        return List.copyOf(marked);
    }

    private Study study(JsonNode item) {
        if (!item.isObject() || studyStudentIdPointer == null) return null;
        String studentId = positiveText(item.at(studyStudentIdPointer));
        String groupId = positiveText(item.at(studyGroupIdPointer));
        String semester = positiveText(item.at(studySemesterPointer));
        if (studentId == null || groupId == null || semester == null) return null;
        String title = text(item.at(studyGroupTitlePointer));
        return new Study(studentId, groupId, semester, title != null ? title : groupId,
                positiveText(item.at(studyPlanIdPointer)), false);
    }

    private Study legacyStudy(JsonNode source) {
        String rawStudentId = optionalProfileValue(source, "studentId");
        String rawSemester = optionalProfileValue(source, "semester");
        String studentId = positiveId(rawStudentId) ? rawStudentId : null;
        String semester = positiveId(rawSemester) ? rawSemester : null;
        if (studentId == null || semester == null) return null;
        String rawGroupId = groupId(source);
        String rawPlanId = planId(source);
        String groupId = positiveId(rawGroupId) ? rawGroupId : null;
        String title = groupTitle(source);
        return new Study(studentId, groupId, semester, title != null ? title : groupId,
                positiveId(rawPlanId) ? rawPlanId : null, false);
    }

    private static boolean positiveId(String value) {
        return value != null && value.matches("[1-9][0-9]{0,17}");
    }

    private static String positiveText(JsonNode value) {
        String text = text(value);
        return positiveId(text) ? text : null;
    }

    private static String text(JsonNode value) {
        if (value == null || value.isMissingNode() || value.isNull()) return null;
        String text = value.isString() || value.isIntegralNumber() ? value.asText().strip() : "";
        return text.isBlank() || text.length() > 128 ? null : text;
    }

    /** Массив записей из селектора профиля: {@code /data/studies/0/id} → {@code /data/studies}. */
    private static JsonPointer studiesArray(JsonPointer studentId) {
        String raw = studentId.toString();
        int marker = raw.indexOf("/0/");
        return marker > 0 ? JsonPointer.compile(raw.substring(0, marker)) : null;
    }

    /** Селектор поля записи: суффикс после {@code /0}, иначе значение по умолчанию для формы ТПУ. */
    private static JsonPointer relativeStudy(JsonPointer pointer, JsonPointer array, String fallback) {
        String raw = pointer.toString();
        String prefix = array.toString() + "/0/";
        if (raw.startsWith(prefix)) {
            return JsonPointer.compile("/" + raw.substring(prefix.length()));
        }
        return JsonPointer.compile(fallback);
    }

    JsonNode items(String resource, JsonNode response) {
        return items(resource, response, Map.of(), null);
    }

    JsonNode items(String resource, JsonNode response, Map<String, String> planKinds, String currentSemester) {
        return items(resource, response, planKinds, currentSemester, null);
    }

    /** Список занятий запасного /client/rasp/event/list: его массив лежит в другом селекторе, чем у /rasp/event. */
    JsonNode scheduleListItems(JsonNode response) {
        return items("schedule", response, Map.of(), null, scheduleListItems);
    }

    /** Сырой массив расписания — даты занятий нужны до проекции, где остаётся только день недели и время. */
    JsonNode scheduleItems(JsonNode response) {
        return response.at(pointer(config.path("schedule"), "items"));
    }

    private JsonNode items(String resource, JsonNode response, Map<String, String> planKinds, String currentSemester,
                           JsonPointer itemsPointer) {
        var section = config.path(resource);
        if ("attendance".equals(resource) && "empty".equals(attendanceMode)) {
            return JsonNodeFactory.instance.arrayNode();
        }
        if ("absences".equals(resource) && "empty".equals(absencesMode)) {
            return JsonNodeFactory.instance.arrayNode();
        }
        var items = response.at(itemsPointer != null ? itemsPointer : pointer(section, "items"));
        if (!items.isArray() || items.size() > 1500) throw AcademicJsonTransport.unavailable();
        if ("grades".equals(resource) && "tpu_checkpoints".equals(gradesMode)) {
            return checkpointGrades(section, items, planKinds);
        }

        List<ObjectNode> rows = new ArrayList<>();
        for (var item : items) {
            var projected = JsonNodeFactory.instance.objectNode();
            for (String field : FIELDS.get(resource)) {
                var value = "schedule".equals(resource)
                        ? scheduleValue(item, field)
                        : item.at(pointer(section.path("fields"), field));
                if (value == null || value.isMissingNode() || value.isNull()) {
                    boolean optional = "schedule".equals(resource)
                            && ("room".equals(field) ? optionalRoom : OPTIONAL_SCHEDULE_FIELDS.contains(field));
                    if (optional) {
                        projected.put(field, "");
                        continue;
                    }
                    throw AcademicJsonTransport.unavailable();
                }
                if (value.isString() && value.asText().length() > 512) {
                    throw AcademicJsonTransport.unavailable();
                }
                projected.set(field, value);
            }
            try {
                if ("schedule".equals(resource)) {
                    var fields = section.path("fields");
                    for (String optional : OPTIONAL_SCHEDULE_FIELDS) {
                        var ptrNode = fields.path(optional);
                        if (ptrNode.isMissingNode() || ptrNode.isNull()) continue;
                        var value = item.at(pointer(fields, optional));
                        if (value.isMissingNode() || value.isNull()) continue;
                        String text = value.isString() || value.isIntegralNumber() ? value.asText().strip() : "";
                        if (text.length() > 512) throw AcademicJsonTransport.unavailable();
                        if (!text.isBlank()) projected.put(optional, text);
                    }
                    normalizeSchedule(projected);
                }
                if ("attendance".equals(resource)) normalizeAttendance(section, projected);
                if ("grades".equals(resource)) {
                    var kindPointer = optionalPointer(section.path("fields"), "kind");
                    if (kindPointer != null) putKind(item.at(kindPointer), projected);
                    if (!projected.has("kind")) {
                        putPlanKind(projected, planKinds, projected.path("subject").asText(null),
                                semesterValue(item, section.path("fields"), projected.path("subject").asText(null)));
                    }
                }
                if ("absences".equals(resource)) {
                    putPlanKind(projected, planKinds, projected.path("subject").asText(null), currentSemester);
                }
                AcademicFixtureSchema.validateRow(resource, projected);
            } catch (IllegalStateException | DateTimeParseException failure) {
                throw AcademicJsonTransport.unavailable();
            }
            rows.add(projected);
        }
        if ("schedule".equals(resource)) {
            rows.sort(Comparator.comparing((ObjectNode r) -> DayOfWeek.valueOf(r.path("dayOfWeek").asText()))
                    .thenComparing(r -> r.path("start").asText()));
        }
        var result = JsonNodeFactory.instance.arrayNode();
        rows.forEach(result::add);
        return result;
    }

    /**
     * Значение поля расписания: обычный JSON Pointer или путь со звёздочкой по массиву ({@code /lichnost/*&#47;title}).
     * Звёздочка собирает все строковые значения; преподаватели склеиваются через «, ».
     */
    private JsonNode scheduleValue(JsonNode item, String field) {
        Selector selector = scheduleSelectors.get(field);
        if (selector == null) {
            return null;
        }
        if (!selector.wildcard()) {
            var value = item.at(selector.pointer());
            if (!OPTIONAL_SCHEDULE_FIELDS.contains(field)) {
                return value;
            }
            if (value.isMissingNode() || value.isNull() || !(value.isString() || value.isIntegralNumber())) {
                return null;
            }
            String text = value.asText().strip();
            if (text.length() > 512) {
                throw AcademicJsonTransport.unavailable();
            }
            return JsonNodeFactory.instance.textNode(text);
        }
        List<JsonNode> matches = new ArrayList<>();
        collect(item, selector.segments(), 0, matches);
        List<String> values = new ArrayList<>();
        for (JsonNode match : matches) {
            if (match.isMissingNode() || match.isNull()) continue;
            if (!(match.isString() || match.isIntegralNumber())) continue;
            String text = match.asText().strip();
            if (!text.isBlank()) values.add(text);
        }
        String joined = String.join(", ", values);
        if (joined.length() > 512) {
            throw AcademicJsonTransport.unavailable();
        }
        return JsonNodeFactory.instance.textNode(joined);
    }

    private static void collect(JsonNode node, List<String> segments, int index, List<JsonNode> matches) {
        if (index == segments.size()) {
            matches.add(node);
            return;
        }
        String segment = segments.get(index);
        if ("*".equals(segment)) {
            if (node.isArray()) {
                for (JsonNode child : node) collect(child, segments, index + 1, matches);
            }
            return;
        }
        if (node.isObject()) collect(node.path(segment), segments, index + 1, matches);
    }

    private static Map<String, Selector> scheduleSelectors(JsonNode fields, String schedulePath) {
        Map<String, Selector> selectors = new LinkedHashMap<>();
        for (String field : SCHEDULE_FIELDS) {
            var node = fields.path(field);
            if (node.isMissingNode() || node.isNull()) {
                if (!OPTIONAL_SCHEDULE_FIELDS.contains(field)) {
                    throw new IllegalArgumentException("Нет селектора поля расписания: " + field);
                }
                continue;
            }
            if (!node.isString() || node.asText().isEmpty() || node.asText().length() > 250) {
                throw new IllegalArgumentException("Некорректный селектор учебного контракта");
            }
            String raw = node.asText();
            if (raw.contains("*")) {
                if (!"teacher".equals(field)) {
                    throw new IllegalArgumentException("Звёздочка в селекторе расписания допустима только для teacher");
                }
                selectors.put(field, new Selector(null, segments(raw)));
            } else {
                selectors.put(field, new Selector(JsonPointer.compile(raw), null));
            }
        }
        // Живой /rasp/event ТПУ отдаёт корпус, преподавателей и вид занятия отдельными полями.
        // Старые контракты на стенде могли не содержать этих селекторов — добавляем их по умолчанию,
        // чтобы корпус и преподаватель не оставались пустыми до правки файла контракта.
        if ("/rasp/event".equals(schedulePath)) {
            selectors.putIfAbsent("building", new Selector(JsonPointer.compile("/place/korpus"), null));
            selectors.putIfAbsent("teacher", new Selector(null, List.of("lichnost", "*", "title")));
            selectors.putIfAbsent("kind", new Selector(JsonPointer.compile("/tip/full_name"), null));
        }
        return Map.copyOf(selectors);
    }

    private static List<String> segments(String raw) {
        if (!raw.startsWith("/")) {
            throw new IllegalArgumentException("Некорректный селектор учебного контракта");
        }
        String[] parts = raw.substring(1).split("/", -1);
        List<String> segments = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (part.isEmpty() || (part.contains("*") && !part.equals("*"))) {
                throw new IllegalArgumentException("Некорректный селектор учебного контракта");
            }
            segments.add(part.replace("~1", "/").replace("~0", "~"));
        }
        return List.copyOf(segments);
    }

    private static JsonNode checkpointGrades(JsonNode section, JsonNode items, Map<String, String> planKinds) {
        var gradeFields = section.path("fields");
        var subjectSelector = gradeFields.path("subject").asText();
        var subjectPtr = pointer(gradeFields, "subject");
        var checkpointsPtr = pointer(section, "checkpoints");
        var scorePtr = pointer(section, "checkpointScore");
        var limitPtr = pointer(section, "checkpointLimit");
        // По умолчанию вид дисциплины берём из соседнего поля position: /subject/name → /subject/position.
        var kindPtr = optionalPointer(gradeFields, "kind");
        if (kindPtr == null) {
            kindPtr = JsonPointer.compile(
                    subjectSelector.endsWith("/name")
                            ? subjectSelector.substring(0, subjectSelector.length() - "/name".length()) + "/position"
                            : "/subject/position");
        }
        var result = JsonNodeFactory.instance.arrayNode();
        for (var item : items) {
            var subjectNode = item.at(subjectPtr);
            String subject = subjectNode.isString() ? subjectNode.asText().strip() : "";
            if (subject.isBlank() || subject.length() > 512) {
                throw AcademicJsonTransport.unavailable();
            }
            String semester = semesterValue(item, gradeFields, subject);
            var checkpoints = item.at(checkpointsPtr);
            if (!checkpoints.isArray()) {
                throw AcademicJsonTransport.unavailable();
            }
            double totalScore = 0.0;
            long totalLimit = 0L;
            for (var cp : checkpoints) {
                var limitNode = cp.at(limitPtr);
                if (!limitNode.isNumber()) continue;
                int limit = limitNode.asInt(0);
                if (limit <= 0) continue;
                var scoreNode = cp.at(scorePtr);
                double score = scoreNode.isNumber() ? scoreNode.asDouble(0.0) : 0.0;
                if (!Double.isFinite(score) || score < 0.0) {
                    throw AcademicJsonTransport.unavailable();
                }
                totalScore += score;
                totalLimit += limit;
            }
            var projected = JsonNodeFactory.instance.objectNode();
            projected.put("subject", subject);
            if (totalLimit > 0 && totalLimit <= Integer.MAX_VALUE) {
                int maxScore = (int) totalLimit;
                int score = (int) Math.min(maxScore, Math.max(0L, Math.round(totalScore)));
                projected.put("score", score);
                projected.put("maxScore", maxScore);
            }
            putKind(item.at(kindPtr), projected);
            if (!projected.has("kind")) {
                putPlanKind(projected, planKinds, subject, semester);
            }
            try {
                AcademicFixtureSchema.validateRow("grades", projected);
            } catch (IllegalStateException failure) {
                throw AcademicJsonTransport.unavailable();
            }
            result.add(projected);
        }
        return result;
    }

    /**
     * Переносит вид дисциплины, если API ТПУ его вернул текстом; пустое или отсутствующее значение,
     * а также числовой идентификатор (position — это позиция дисциплины в плане, а не вид контроля) не добавляем.
     */
    private static void putKind(JsonNode value, ObjectNode row) {
        if (value == null || value.isMissingNode() || value.isNull()) return;
        if (!value.isString()) return;
        String text = value.asText().strip();
        if (text.isBlank()) return;
        if (text.length() > 512) throw AcademicJsonTransport.unavailable();
        row.put("kind", text);
    }

    private static void putPlanKind(ObjectNode row, Map<String, String> planKinds, String subject, String semester) {
        if (row.has("kind") || planKinds == null || planKinds.isEmpty() || subject == null || semester == null) return;
        String kind = planKinds.get(TpuStudyPlan.key(subject, semester));
        if (kind != null) row.put("kind", kind);
    }

    private static String semesterValue(JsonNode item, JsonNode gradeFields, String subject) {
        if (subject == null || subject.isBlank()) return null;
        var semesterPtr = optionalPointer(gradeFields, "semester");
        if (semesterPtr == null) {
            var subjectSelector = gradeFields.path("subject");
            String raw = subjectSelector.isString() ? subjectSelector.asText() : "";
            semesterPtr = JsonPointer.compile(raw.endsWith("/name")
                    ? raw.substring(0, raw.length() - "/name".length()) + "/semester"
                    : "/subject/semester");
        }
        var value = item.at(semesterPtr);
        if (value == null || value.isMissingNode() || value.isNull()) return null;
        if (!(value.isString() || value.isIntegralNumber())) return null;
        String semester = value.asText().strip();
        return semester.isEmpty() || semester.length() > 32 ? null : semester;
    }

    private static void normalizeSchedule(ObjectNode row) {
        var start = LocalDateTime.parse(row.path("start").asText().replace(' ', 'T'));
        var end = LocalDateTime.parse(row.path("end").asText().replace(' ', 'T'));
        if (!start.toLocalDate().equals(end.toLocalDate())) throw AcademicJsonTransport.unavailable();
        row.put("dayOfWeek", start.getDayOfWeek().name());
        row.put("start", start.format(CLOCK));
        row.put("end", end.format(CLOCK));
    }

    private static void normalizeAttendance(JsonNode section, ObjectNode row) {
        var configured = section.path("statusValues").path(row.path("status").asText());
        if (configured.isString()) row.put("status", configured.asText());
    }

    private static String mode(JsonNode section, String defaultMode, String altMode) {
        var node = section.path("mode");
        if (node.isMissingNode() || node.isNull()) return defaultMode;
        if (!node.isString()) throw new IllegalArgumentException("Некорректный режим учебного контракта");
        String value = node.asText();
        if (!value.equals(defaultMode) && !value.equals(altMode)) {
            throw new IllegalArgumentException("Неизвестный режим учебного контракта");
        }
        return value;
    }

    private static String optionalPath(JsonNode section, String name) {
        var node = section.path(name);
        if (node.isMissingNode() || node.isNull()) return null;
        if (!node.isString()) throw new IllegalArgumentException("Некорректный путь учебного контракта");
        String path = node.asText();
        if (path.isBlank()) return null;
        if (path.length() > 128 || path.contains("..") || path.contains("//") || !SAFE_PATH.matcher(path).matches()) {
            throw new IllegalArgumentException("Недопустимый путь учебного контракта");
        }
        return path;
    }

    private static JsonPointer pointer(JsonNode section, String name) {
        var value = section.path(name);
        if (!value.isString()) throw new IllegalArgumentException("Некорректный селектор учебного контракта");
        String raw = value.asText();
        if (raw.length() > 250 || (raw.isEmpty() && !"items".equals(name))) {
            throw new IllegalArgumentException("Некорректный селектор учебного контракта");
        }
        return JsonPointer.compile(raw);
    }

    private static JsonPointer optionalPointer(JsonNode section, String name) {
        var value = section.path(name);
        if (value.isMissingNode() || value.isNull()) return null;
        return pointer(section, name);
    }
}
