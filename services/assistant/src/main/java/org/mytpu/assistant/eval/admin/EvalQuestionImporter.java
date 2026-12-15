package org.mytpu.assistant.eval.admin;

import java.util.List;

import org.mytpu.assistant.eval.EvalQuestion;
import org.mytpu.assistant.eval.EvalQuestions;
import org.springframework.stereotype.Service;

/** Идемпотентный импорт набора вопросов из образа assistant ({@code eval/questions.jsonl}). */
@Service
public class EvalQuestionImporter {
    private final EvalQuestionStore store;

    public EvalQuestionImporter(EvalQuestionStore store) {
        this.store = store;
    }

    public EvalImportResult importBundled() {
        return importQuestions(EvalQuestions.loadClasspath());
    }

    public EvalImportResult importQuestions(List<EvalQuestion> questions) {
        int added = store.insertMissing(questions);
        return new EvalImportResult(added, store.count());
    }
}
