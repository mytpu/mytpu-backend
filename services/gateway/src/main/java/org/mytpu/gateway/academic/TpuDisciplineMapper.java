package org.mytpu.gateway.academic;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Разбор ответов {@code /client/deaneries/grades/get-disciplines} и {@code get-discipline-detail} ТПУ.
 */
final class TpuDisciplineMapper {
    private static final int MAX_DISCIPLINES = 200;
    private static final int MAX_ACTIVITIES = 300;
    private static final int MAX_TEXT = 512;

    private TpuDisciplineMapper() { }

    static ArrayNode disciplines(JsonNode response) {
        JsonNode list = response.path("data").path("discipline");
        if (!list.isArray() || list.size() > MAX_DISCIPLINES) {
            throw AcademicJsonTransport.unavailable();
        }
        ArrayNode result = JsonNodeFactory.instance.arrayNode();
        for (JsonNode item : list) {
            if (!item.isObject()) {
                throw AcademicJsonTransport.unavailable();
            }
            int disciplineId = positiveInt(item.path("discipline_id"));
            String name = requiredText(item.path("name"));
            int assessmentTypeId = positiveInt(item.path("assessment_type_id"));

            ObjectNode row = JsonNodeFactory.instance.objectNode();
            row.put("disciplineId", disciplineId);
            row.put("name", name);
            row.put("assessmentTypeId", assessmentTypeId);
            putKind(row, item.path("assessment_type"));
            row.put("totalHours", nonNegativeInt(item.path("total_hours")));
            row.put("classroomHours", nonNegativeInt(item.path("classroom_hours")));
            row.put("credits", nonNegativeInt(item.path("credits")));
            putOptionalNumber(row, "score", item.path("score"));
            putOptionalText(row, "gradeTitle", item.path("grade_title"));
            putOptionalText(row, "literaTitle", item.path("litera_title"));
            putOptionalText(row, "assessmentDate", item.path("assessment_date"));
            result.add(row);
        }
        return result;
    }

    static ObjectNode detail(JsonNode response) {
        JsonNode data = response.path("data");
        if (!data.isObject()) {
            throw AcademicJsonTransport.unavailable();
        }
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        putAssessment(out, "continuousAssessment", data.path("continuous_assessment"));
        putAssessment(out, "midtermAssessment", data.path("midterm_assessment"));
        putAssessment(out, "finalAssessment", data.path("final_assessment"));
        JsonNode missed = data.path("missed_contact_hours");
        if (missed.isIntegralNumber() && missed.canConvertToInt() && missed.asInt() >= 0) {
            out.put("missedContactHours", missed.asInt());
        }
        ArrayNode activities = out.putArray("gradedActivities");
        JsonNode rawActivities = data.path("graded_activities");
        if (rawActivities.isArray()) {
            if (rawActivities.size() > MAX_ACTIVITIES) {
                throw AcademicJsonTransport.unavailable();
            }
            for (JsonNode entry : rawActivities) {
                if (!entry.isObject()) {
                    throw AcademicJsonTransport.unavailable();
                }
                ObjectNode activity = JsonNodeFactory.instance.objectNode();
                putOptionalText(activity, "type", entry.path("type"));
                JsonNode number = entry.path("number");
                if (number.isIntegralNumber() && number.canConvertToInt() && number.asInt() >= 0) {
                    activity.put("number", number.asInt());
                }
                putOptionalText(activity, "name", entry.path("name"));
                activity.put("required", entry.path("required").asBoolean(false));
                putOptionalText(activity, "dueDate", entry.path("due_date"));
                putOptionalNumber(activity, "minScore", entry.path("min_score"));
                putOptionalNumber(activity, "maxScore", entry.path("max_score"));
                putOptionalNumber(activity, "score", entry.path("score"));
                putOptionalText(activity, "assessmentDate", entry.path("assessment_date"));
                activities.add(activity);
            }
        }
        return out;
    }

    private static void putAssessment(ObjectNode target, String name, JsonNode node) {
        if (node == null || !node.isObject()) {
            return;
        }
        ObjectNode summary = JsonNodeFactory.instance.objectNode();
        putOptionalNumber(summary, "score", node.path("score"));
        putOptionalNumber(summary, "maxScore", node.path("max_score"));
        putOptionalNumber(summary, "minScore", node.path("min_score"));
        if (!summary.isEmpty()) {
            target.set(name, summary);
        }
    }

    private static int positiveInt(JsonNode node) {
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.asInt() <= 0) {
            throw AcademicJsonTransport.unavailable();
        }
        return node.asInt();
    }

    private static int nonNegativeInt(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return 0;
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.asInt() < 0) {
            throw AcademicJsonTransport.unavailable();
        }
        return node.asInt();
    }

    private static String requiredText(JsonNode node) {
        if (!node.isString()) {
            throw AcademicJsonTransport.unavailable();
        }
        String text = node.asText().strip();
        if (text.isBlank() || text.length() > MAX_TEXT) {
            throw AcademicJsonTransport.unavailable();
        }
        return text;
    }

    /** Приводит написание вида контроля к формату TpuStudyPlan и фронтенда (с «ё»). */
    private static void putKind(ObjectNode target, JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull() || !node.isString()) {
            return;
        }
        String text = node.asText().strip();
        if (text.isBlank()) {
            return;
        }
        if (text.length() > MAX_TEXT) {
            throw AcademicJsonTransport.unavailable();
        }
        String normalized = switch (text) {
            case "Зачет" -> "Зачёт";
            case "Дифференцированный зачет" -> "Дифференцированный зачёт";
            default -> text;
        };
        target.put("kind", normalized);
    }

    private static void putOptionalText(ObjectNode target, String field, JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull() || !node.isString()) {
            return;
        }
        String text = node.asText().strip();
        if (text.isBlank()) {
            return;
        }
        if (text.length() > MAX_TEXT) {
            throw AcademicJsonTransport.unavailable();
        }
        target.put(field, text);
    }

    private static void putOptionalNumber(ObjectNode target, String field, JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull() || !node.isNumber()) {
            return;
        }
        double value = node.asDouble();
        if (!Double.isFinite(value) || value < 0.0) {
            throw AcademicJsonTransport.unavailable();
        }
        target.put(field, value);
    }
}
