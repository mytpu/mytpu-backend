package org.mytpu.gateway.academic;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

import tools.jackson.core.JsonPointer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

final class TpuAcademicContract {
    private static final Map<String, List<String>> FIELDS = Map.of(
            "grades", List.of("subject", "score", "maxScore"),
            "attendance", List.of("date", "subject", "status"),
            "schedule", List.of("start", "end", "subject", "room"));
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");

    private final JsonNode config;

    TpuAcademicContract(String config, JsonMapper json) {
        try {
            this.config = json.readTree(config);
            if (this.config == null || !this.config.isObject()) {
                throw new IllegalArgumentException("Ожидается объект учебного контракта");
            }
            for (String field : List.of("ownerId", "studentId", "semester", "scheduleRequest")) {
                pointer(this.config.path("profile"), field);
            }
            FIELDS.forEach((resource, fields) -> {
                var section = this.config.path(resource);
                pointer(section, "items");
                fields.forEach(field -> pointer(section.path("fields"), field));
            });
        } catch (IllegalArgumentException | tools.jackson.core.JacksonException failure) {
            throw new IllegalStateException("Для academic-live требуется согласованный контракт TPU_ACADEMIC_CONTRACT");
        }
    }

    String profileValue(JsonNode profile, String field) {
        var value = profile.at(pointer(config.path("profile"), field));
        String text = value.isString() || value.isIntegralNumber() ? value.asText() : "";
        if (text.isBlank() || text.length() > 128) throw AcademicJsonTransport.unavailable();
        return text;
    }

    JsonNode items(String resource, JsonNode response) {
        var section = config.path(resource);
        var items = response.at(pointer(section, "items"));
        if (!items.isArray() || items.size() > 1500) throw AcademicJsonTransport.unavailable();
        var result = JsonNodeFactory.instance.arrayNode();
        for (var item : items) {
            var projected = JsonNodeFactory.instance.objectNode();
            for (String field : FIELDS.get(resource)) {
                var value = item.at(pointer(section.path("fields"), field));
                if (value.isMissingNode() || value.isNull() || (value.isString() && value.asText().length() > 512)) {
                    throw AcademicJsonTransport.unavailable();
                }
                projected.set(field, value);
            }
            try {
                if (resource.equals("schedule")) normalizeSchedule(projected);
                if (resource.equals("attendance")) normalizeAttendance(section, projected);
                AcademicFixtureSchema.validateRow(resource, projected);
            } catch (IllegalStateException | DateTimeParseException failure) {
                throw AcademicJsonTransport.unavailable();
            }
            result.add(projected);
        }
        return result;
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

    private static JsonPointer pointer(JsonNode section, String name) {
        var value = section.path(name);
        if (!value.isString()) throw new IllegalArgumentException("Некорректный селектор учебного контракта");
        String raw = value.asText();
        if (raw.length() > 250 || (raw.isEmpty() && !"items".equals(name))) {
            throw new IllegalArgumentException("Некорректный селектор учебного контракта");
        }
        return JsonPointer.compile(raw);
    }
}
