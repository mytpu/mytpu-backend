package org.mytpu.assistant.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EvalScorerTest {

    @Test
    @DisplayName("Метрики: инструмент, аргументы по корню, факты ответа, прямой путь, токены и пороги")
    void calculatesReport() {
        List<EvalQuestion> questions = List.of(
                question("q1", "docs_search", Map.of("query", "справка об обучении"), List.of("5 рабочих дней"), false),
                question("q2", "rasp_find", Map.of("query", "10 корпус"), List.of("пр. Ленина, 2"), true),
                question("q3", null, Map.of(), List.of(), true),
                question("q4", null, Map.of(), List.of(), true),
                question("q5", "docs_search", Map.of("query", "диплом"), List.of("офис 210"), false));
        List<EvalAttempt> attempts = List.of(
                new EvalAttempt("Справку выдают в течение 5 рабочих дней.", "llm",
                        List.of(new EvalAttempt.ToolCall("docs_search", Map.of("query", "как получить справку об обучении"))),
                        100, 20, 1000, null),
                new EvalAttempt("10 корпус — пр. Ленина, 2", "direct",
                        List.of(new EvalAttempt.ToolCall("rasp_find", Map.of("query", "Учебный корпус № 10"))),
                        0, 0, 500, null),
                new EvalAttempt("Здравствуйте!", "direct", List.of(), 0, 0, 10, null),
                new EvalAttempt("Я помогаю только с вопросами о ТПУ.", "llm",
                        List.of(new EvalAttempt.ToolCall("docs_search", Map.of("query", "выборы"))), 50, 10, 50, null),
                EvalAttempt.error("upstream_unavailable", 2000));

        EvalReport report = EvalScorer.score(questions, attempts, 10, 20);

        assertEquals(5, report.total());
        assertEquals(1, report.errors());
        assertEquals(3, report.toolCorrect(), "q1, q2, q3; q4 вызвал лишний инструмент, q5 — ошибка");
        assertEquals(2, report.argsChecked(), "у q5 ошибка, у q3/q4 инструмента нет");
        assertEquals(2, report.argsCorrect());
        assertEquals(2, report.answerChecked());
        assertEquals(2, report.answerCorrect());
        assertEquals(2, report.direct());
        assertEquals(3, report.expectedDirect());
        assertEquals(150, report.promptTokens());
        assertEquals(30, report.completionTokens());
        assertTrue(report.costConfigured());
        assertEquals(0.0021, report.estimatedCost(), 1e-9);
        assertEquals(712.0, report.averageMillis(), 0.01);
        assertEquals(2000, report.p95Millis());
        assertFalse(report.toolThresholdMet(), "3/5 = 60% < 90%");
        assertTrue(report.answerThresholdMet(), "2/2 = 100% ≥ 95%");
        assertTrue(report.directThresholdMet(), "2/5 = 40% ≥ 40%");
        assertFalse(report.rows().get(3).toolCorrect(), "ожидался отказ без инструмента");
        assertTrue(report.rows().get(4).answerChecked() == false);
    }

    @Test
    @DisplayName("Слова аргументов сравниваются по корню, числа — только точно")
    void matchesArgumentsLooselyForWords() {
        assertTrue(EvalScorer.valueMatches("справка об обучении", "как получить справку об обучении"));
        assertTrue(EvalScorer.valueMatches("10 корпус", "Учебный корпус № 10"));
        assertFalse(EvalScorer.valueMatches("10 корпус", "Учебный корпус № 2"));
        assertFalse(EvalScorer.valueMatches("8К31", "8К32"));
        assertTrue(EvalScorer.valueMatches("справка подтверждающая статус студента", "справка о статусе студента"));
        assertFalse(EvalScorer.valueMatches("08-31", "расписание занятий"));
    }

    @Test
    @DisplayName("Квитанции кавычек в ответе не мешают проверке фактов")
    void ignoresQuotesInAnswerFacts() {
        EvalQuestion question = question("q1", "docs_search", Map.of(),
                List.of("«отлично» и «хорошо»"), false);
        EvalReport report = EvalScorer.score(List.of(question),
                List.of(new EvalAttempt("Нужны оценки отлично и хорошо.", "llm", List.of(), 0, 0, 1, null)),
                0, 0);

        assertTrue(report.answerCorrect() == 1);
        assertFalse(report.costConfigured());
    }

    @Test
    @DisplayName("Словоформы и падежи в ответе не роняют факт, цифры остаются строгими")
    void matchesAnswerFactsByWordForms() {
        EvalQuestion question = question("q1", "docs_search", Map.of(),
                List.of("отсутствие академической задолженности", "2 раза в год"), false);
        EvalReport report = EvalScorer.score(List.of(question),
                List.of(new EvalAttempt("Отсутствие академических задолженностей, 2 раза в год.", "llm", List.of(), 0, 0, 1, null)),
                0, 0);
        assertTrue(report.answerCorrect() == 1);

        EvalReport wrongNumber = EvalScorer.score(List.of(question),
                List.of(new EvalAttempt("Отсутствие академических задолженностей, 3 раза в год.", "llm", List.of(), 0, 0, 1, null)),
                0, 0);
        assertTrue(wrongNumber.answerCorrect() == 0);
    }

    private static EvalQuestion question(String id, String tool, Map<String, String> args, List<String> facts,
                                         boolean directOk) {
        return new EvalQuestion(id, "вопрос " + id, "intent", tool, args, facts, null, directOk, null);
    }
}
