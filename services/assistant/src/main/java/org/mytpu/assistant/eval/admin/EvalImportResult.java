package org.mytpu.assistant.eval.admin;

/** Результат импорта набора вопросов: сколько добавлено и сколько всего строк в таблице. */
public record EvalImportResult(int added, int total) {
}
