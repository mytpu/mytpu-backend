package org.mytpu.assistant.eval;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Метрики профиля eval (specs/assistant/spec.md, шаг 11): верный инструмент, верные аргументы, факты ответа
 * из данных, доля прямого пути, задержка, токены и стоимость по тарифу из настроек.
 */
public final class EvalScorer {
    public static final double TOOL_THRESHOLD = 0.90;
    public static final double ANSWER_THRESHOLD = 0.95;
    public static final double DIRECT_THRESHOLD = 0.40;

    private EvalScorer() {
    }

    public static EvalReport score(List<EvalQuestion> questions, List<EvalAttempt> attempts,
                                   double promptPricePerMillion, double completionPricePerMillion) {
        if (questions.size() != attempts.size()) {
            throw new IllegalArgumentException("вопросов " + questions.size() + ", результатов " + attempts.size());
        }
        if (promptPricePerMillion < 0 || completionPricePerMillion < 0) {
            throw new IllegalArgumentException("цена за токен не может быть отрицательной");
        }

        List<EvalReport.Row> rows = new ArrayList<>(questions.size());
        List<Long> durations = new ArrayList<>(questions.size());
        int errors = 0;
        int toolCorrect = 0;
        int argsChecked = 0;
        int argsCorrect = 0;
        int answerChecked = 0;
        int answerCorrect = 0;
        int direct = 0;
        int expectedDirect = 0;
        long promptTokens = 0;
        long completionTokens = 0;

        for (int i = 0; i < questions.size(); i++) {
            EvalQuestion question = questions.get(i);
            EvalAttempt attempt = attempts.get(i);
            boolean error = attempt.error() != null;
            if (error) {
                errors++;
            }
            boolean toolOk = !error && toolCorrect(question, attempt.calls());
            boolean argsCheckedRow = !error && question.tool() != null;
            boolean argsOk = argsCheckedRow && argsCorrect(question, attempt.calls());
            boolean answerCheckedRow = !error && !question.mustContain().isEmpty();
            boolean answerOk = answerCheckedRow && answerCorrect(question, attempt.answer());
            boolean directRow = !error && "direct".equals(attempt.outcome());

            if (toolOk) {
                toolCorrect++;
            }
            if (argsCheckedRow) {
                argsChecked++;
                if (argsOk) {
                    argsCorrect++;
                }
            }
            if (answerCheckedRow) {
                answerChecked++;
                if (answerOk) {
                    answerCorrect++;
                }
            }
            if (question.directOk()) {
                expectedDirect++;
            }
            if (directRow) {
                direct++;
            }
            promptTokens += attempt.promptTokens();
            completionTokens += attempt.completionTokens();
            durations.add(attempt.durationMillis());

            rows.add(new EvalReport.Row(question, attempt.answer(), attempt.outcome(), attempt.calls(), toolOk,
                    argsCheckedRow, argsOk, answerCheckedRow, answerOk, directRow, attempt.promptTokens(),
                    attempt.completionTokens(), attempt.durationMillis(), attempt.error()));
        }

        int total = questions.size();
        double toolRate = rate(toolCorrect, total);
        double argsRate = rate(argsCorrect, argsChecked);
        double answerRate = rate(answerCorrect, answerChecked);
        double directRate = rate(direct, total);
        durations.sort(Long::compareTo);
        long p95 = durations.isEmpty()
                ? 0
                : durations.get((int) Math.ceil(durations.size() * 0.95) - 1);
        double average = durations.isEmpty()
                ? 0
                : durations.stream().mapToLong(Long::longValue).average().orElse(0);
        boolean costConfigured = promptPricePerMillion > 0 || completionPricePerMillion > 0;
        double cost = (promptTokens * promptPricePerMillion + completionTokens * completionPricePerMillion)
                / 1_000_000.0;

        return new EvalReport(rows, total, errors, toolCorrect, toolRate, argsChecked, argsCorrect, argsRate,
                answerChecked, answerCorrect, answerRate, direct, directRate, expectedDirect, promptTokens,
                completionTokens, costConfigured, cost, average, p95,
                total > 0 && toolRate >= TOOL_THRESHOLD,
                answerChecked > 0 && answerRate >= ANSWER_THRESHOLD,
                total > 0 && directRate >= DIRECT_THRESHOLD);
    }

    private static double rate(int correct, int checked) {
        return checked == 0 ? 0 : correct / (double) checked;
    }

    /** Ожидаемый инструмент null означает «инструмент вызывать нельзя» — это тоже проверяется. */
    private static boolean toolCorrect(EvalQuestion question, List<EvalAttempt.ToolCall> calls) {
        Set<String> called = new LinkedHashSet<>();
        for (EvalAttempt.ToolCall call : calls) {
            called.add(call.tool());
        }
        if (question.tool() == null) {
            return called.isEmpty();
        }
        return called.contains(question.tool());
    }

    /** Аргументы сверяются с фактическим вызовом ожидаемого инструмента (слова — по общему корню). */
    private static boolean argsCorrect(EvalQuestion question, List<EvalAttempt.ToolCall> calls) {
        if (question.args().isEmpty()) {
            return true;
        }
        for (EvalAttempt.ToolCall call : calls) {
            if (!question.tool().equals(call.tool())) {
                continue;
            }
            boolean all = true;
            for (var expected : question.args().entrySet()) {
                boolean hasKey = call.arguments().containsKey(expected.getKey());
                Object actual = call.arguments().get(expected.getKey());
                if (!hasKey || actual == null || !valueMatches(expected.getValue(), String.valueOf(actual))) {
                    all = false;
                    break;
                }
            }
            if (all) {
                return true;
            }
        }
        return false;
    }

    private static boolean answerCorrect(EvalQuestion question, String answer) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        String text = normalizeAnswer(answer);
        for (String fact : question.mustContain()) {
            String expected = normalizeAnswer(fact);
            if (!expected.isEmpty() && !text.contains(expected)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Сравнение значения аргумента: точное совпадение или все значимые слова ожидаемого значения находят слово
     * фактического (числа — только точно, слова от 5 букв — по общему префиксу: «справка» ≈ «справку»).
     */
    static boolean valueMatches(String expected, String actual) {
        String e = normalizeValue(expected);
        String a = normalizeValue(actual);
        if (e.equals(a)) {
            return true;
        }
        List<String> expectedTokens = tokens(e);
        List<String> actualTokens = tokens(a);
        if (expectedTokens.isEmpty() || actualTokens.isEmpty()) {
            return false;
        }
        for (String want : expectedTokens) {
            if (actualTokens.stream().noneMatch(got -> tokenMatches(want, got))) {
                return false;
            }
        }
        return true;
    }

    private static boolean tokenMatches(String expected, String actual) {
        if (expected.equals(actual)) {
            return true;
        }
        if (expected.length() < 5 || actual.length() < 5) {
            return false;
        }
        int common = 0;
        int limit = Math.min(expected.length(), actual.length());
        while (common < limit && expected.charAt(common) == actual.charAt(common)) {
            common++;
        }
        return common >= 5;
    }

    private static String normalizeValue(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replace('ё', 'е').strip();
    }

    private static List<String> tokens(String value) {
        if (value.isBlank()) {
            return List.of();
        }
        return List.of(value.split("[^\\p{L}\\p{N}]+"));
    }

    private static String normalizeAnswer(String value) {
        if (value == null) {
            return "";
        }
        return value.toLowerCase(Locale.ROOT).replace('ё', 'е').replace('\u00A0', ' ')
                .replaceAll("[«»\"„“”]", "").replaceAll("\\s+", " ").strip();
    }
}
