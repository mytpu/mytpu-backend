package org.mytpu.gateway.academic;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * Вид контроля дисциплины из публичного учебного плана ТПУ
 * ({@code /up-viewer/ru/rs/up/UPContentBySemestr/<plan_id>}).
 */
final class TpuStudyPlan {
    private static final int MAX_ROWS = 2000;
    private static final Pattern HEADER = Pattern.compile("^\\s*Семестр\\s+\\d+\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SEMESTER = Pattern.compile("[0-9]{1,2}");

    private TpuStudyPlan() { }

    static Map<String, String> parse(JsonNode response) {
        var rows = response.path("plan").path("rows");
        if (!rows.isArray() || rows.size() > MAX_ROWS) {
            throw new IllegalArgumentException("Некорректный учебный план");
        }
        var kinds = new HashMap<String, String>();
        for (var row : rows) {
            if (!row.isObject()) throw new IllegalArgumentException("Некорректная строка учебного плана");
            String name = text(row.path("name"));
            String index = text(row.path("index"));
            if (name.isBlank() || name.length() > 512 || index.isBlank() || HEADER.matcher(name).matches()) {
                continue;
            }
            var ranked = new HashMap<Integer, String>();
            for (String token : tokens(row.path("attestEkz"))) {
                add(ranked, token, "Экзамен");
            }
            for (String token : tokens(row.path("attestZach"))) {
                boolean starred = token.endsWith("*");
                String semester = starred ? token.substring(0, token.length() - 1).strip() : token;
                add(ranked, semester, starred ? "Дифференцированный зачёт" : "Зачёт");
            }
            for (var entry : ranked.entrySet()) {
                String key = key(name, Integer.toString(entry.getKey()));
                kinds.merge(key, entry.getValue(), (left, right) -> rank(right) > rank(left) ? right : left);
            }
        }
        return Map.copyOf(kinds);
    }

    private static void add(Map<Integer, String> ranked, String token, String kind) {
        String value = token.endsWith("*") ? token.substring(0, token.length() - 1).strip() : token;
        if (!SEMESTER.matcher(value).matches()) return;
        int semester = Integer.parseInt(value);
        if (semester <= 0) return;
        ranked.merge(semester, kind, (left, right) -> rank(right) > rank(left) ? right : left);
    }

    private static int rank(String kind) {
        return switch (kind) {
            case "Экзамен" -> 3;
            case "Дифференцированный зачёт" -> 2;
            default -> 1;
        };
    }

    private static String[] tokens(JsonNode value) {
        if (!value.isString()) return new String[0];
        return value.asText().split(",");
    }

    /** Ключ сопоставления дисциплины: имя без регистра и лишних пробелов + номер семестра. */
    static String key(String name, String semester) {
        String normalizedName = name.strip().toLowerCase(Locale.ROOT).replace('ё', 'е')
                .replaceAll("\\s+", " ");
        String normalizedSemester = semester.strip();
        if (normalizedSemester.matches("[0-9]{1,3}")) {
            normalizedSemester = Integer.toString(Integer.parseInt(normalizedSemester));
        }
        return normalizedName + '\u0000' + normalizedSemester;
    }

    private static String text(JsonNode value) {
        return value.isString() ? value.asText().strip() : "";
    }
}
