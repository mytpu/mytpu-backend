package org.mytpu.assistant.eval.admin;

import java.util.List;

import org.mytpu.assistant.eval.EvalQuestion;

/** Ответ списка вопросов замера: вопросы по возрастанию id и их число. */
public record EvalQuestionsResponse(List<EvalQuestion> questions, int total) {
}
