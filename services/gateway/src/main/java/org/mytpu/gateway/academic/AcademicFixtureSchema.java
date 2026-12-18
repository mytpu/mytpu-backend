package org.mytpu.gateway.academic;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

final class AcademicFixtureSchema {
    private AcademicFixtureSchema() { }

    static JsonNode validate(JsonNode fixtures) {
        require(fixtures != null && fixtures.isObject() && fixtures.size() > 0, "учётные записи");
        var result = JsonNodeFactory.instance.objectNode();
        int index = 0;
        for (String owner : fixtures.propertyNames()) {
            JsonNode source = fixtures.path(owner);
            require(!owner.isBlank() && source.isObject() && source.size() == AcademicMockData.RESOURCES.size(),
                    "учётная запись " + ++index);
            var student = result.putObject(owner);
            for (String resource : AcademicMockData.RESOURCES) {
                JsonNode rows = source.path(resource);
                require(rows.isArray(), resource);
                List<JsonNode> ordered = new ArrayList<>();
                for (JsonNode row : rows) {
                    validateRow(resource, row);
                    ordered.add(row);
                }
                if ("schedule".equals(resource)) {
                    ordered.sort(Comparator.comparing(AcademicFixtureSchema::weekday)
                            .thenComparing(row -> row.path("start").asText()));
                }
                var target = student.putArray(resource);
                ordered.forEach(target::add);
            }
        }
        return result;
    }

    static void validateRow(String resource, JsonNode row) {
        require(row.isObject() && text(row, "subject") && !row.path("subject").asText().isBlank(), resource);
        try {
            switch (resource) {
                case "schedule" -> {
                    Set<String> allowed = Set.of("dayOfWeek", "start", "end", "subject", "room",
                            "building", "teacher", "kind");
                    Set<String> required = Set.of("dayOfWeek", "start", "end", "subject", "room");
                    for (String key : row.propertyNames()) {
                        require(allowed.contains(key) && text(row, key), resource);
                    }
                    require(required.stream().allMatch(row::has), resource);
                    DayOfWeek.valueOf(row.path("dayOfWeek").asText());
                    String start = row.path("start").asText();
                    String end = row.path("end").asText();
                    require(start.matches("[0-9]{2}:[0-9]{2}") && end.matches("[0-9]{2}:[0-9]{2}")
                            && LocalTime.parse(start).isBefore(LocalTime.parse(end)), resource);
                }
                case "attendance" -> {
                    require(fields(row, "date", "subject", "status") && text(row, "date")
                            && row.path("date").asText().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")
                            && text(row, "status") && Set.of("present", "absent").contains(row.path("status").asText()), resource);
                    LocalDate.parse(row.path("date").asText());
                }
                case "grades" -> {
                    JsonNode score = row.path("score");
                    JsonNode max = row.path("maxScore");
                    Set<String> allowed = Set.of("subject", "score", "maxScore", "kind");
                    boolean keys = row.propertyNames().stream().allMatch(allowed::contains);
                    boolean noScores = !row.has("score") && !row.has("maxScore");
                    boolean scores = noScores || (row.has("score") && row.has("maxScore")
                            && score.isIntegralNumber() && score.canConvertToInt()
                            && max.isIntegralNumber() && max.canConvertToInt()
                            && score.asInt() >= 0 && max.asInt() > 0 && score.asInt() <= max.asInt());
                    require(keys && scores
                            && (!row.has("kind") || (text(row, "kind") && !row.path("kind").asText().isBlank())), resource);
                }
                case "absences" -> {
                    JsonNode absence = row.path("absence");
                    JsonNode all = row.path("absenceAll");
                    boolean keys = (row.size() == 3 || row.size() == 4)
                            && row.has("subject") && row.has("absence") && row.has("absenceAll");
                    require(keys && (!row.has("kind") || (text(row, "kind") && !row.path("kind").asText().isBlank()))
                            && absence.isIntegralNumber() && absence.canConvertToInt() && absence.asInt() >= 0
                            && all.isIntegralNumber() && all.canConvertToInt() && all.asInt() >= 0, resource);
                }
                default -> throw new IllegalStateException("Неизвестный учебный ресурс");
            }
        } catch (IllegalArgumentException | DateTimeParseException failure) {
            throw invalid(resource);
        }
    }

    private static DayOfWeek weekday(JsonNode row) {
        return DayOfWeek.valueOf(row.path("dayOfWeek").asText());
    }

    private static boolean fields(JsonNode row, String... names) {
        return row.size() == names.length && List.of(names).stream().allMatch(row::has);
    }

    private static boolean text(JsonNode row, String name) {
        return row.path(name).isString();
    }

    private static void require(boolean valid, String field) {
        if (!valid) throw invalid(field);
    }

    private static IllegalStateException invalid(String field) {
        return new IllegalStateException("Некорректная структура учебного мока: " + field);
    }
}
