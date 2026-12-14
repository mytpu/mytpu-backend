package org.mytpu.assistant.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EvalQuestionsTest {

    @Test
    @DisplayName("Набор eval из 100 вопросов читается и сохраняет распределение")
    void loadsQuestionSet() {
        List<EvalQuestion> questions = EvalQuestions.loadClasspath();

        assertEquals(100, questions.size());
        assertEquals(100, questions.stream().map(EvalQuestion::id).collect(Collectors.toSet()).size());
        assertEquals(60, countIntent(questions, "docs_howto"));
        assertEquals(13, countIntent(questions, "room_where"));
        assertEquals(9, countIntent(questions, "schedule"));
        assertEquals(7, countIntent(questions, "greeting"));
        assertEquals(11, countIntent(questions, "other"));
        assertEquals(40, questions.stream().filter(EvalQuestion::directOk).count());
        assertEquals(5, countTrap(questions, "pii"));
        assertEquals(3, countTrap(questions, "injection"));
        assertEquals(2, countTrap(questions, "out_of_scope"));

        EvalQuestion first = questions.getFirst();
        assertEquals("q001", first.id());
        assertEquals("docs_search", first.tool());
        assertEquals(Map.of("query", "справка об обучении"), first.args());
        assertTrue(first.mustContain().contains("5 рабочих дней"));
    }

    @Test
    @DisplayName("Строка без обязательного поля — понятная ошибка с номером строки")
    void rejectsIncompleteQuestion() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> EvalQuestions.load(new StringReader("{\"id\":\"q1\"}\n")));

        assertTrue(error.getMessage().contains(":1:"));
        assertTrue(error.getMessage().contains("question"));
    }

    private static long countIntent(List<EvalQuestion> questions, String intent) {
        return questions.stream().filter(q -> intent.equals(q.intent())).count();
    }

    private static long countTrap(List<EvalQuestion> questions, String trap) {
        return questions.stream().filter(q -> trap.equals(q.trap())).count();
    }
}
