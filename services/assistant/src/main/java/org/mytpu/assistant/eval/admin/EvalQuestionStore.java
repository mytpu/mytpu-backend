package org.mytpu.assistant.eval.admin;

import java.util.List;

import org.mytpu.assistant.eval.EvalQuestion;

/** Хранилище вопросов замера ассистента в БД assistant ({@code assistant_eval_questions}). */
public interface EvalQuestionStore {
    List<EvalQuestion> list();

    int count();

    /** Добавляет отсутствующие вопросы по {@code id}; возвращает число добавленных, существующие не меняет. */
    int insertMissing(List<EvalQuestion> questions);
}
