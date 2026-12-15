package org.mytpu.assistant.eval.admin;

import java.util.List;

import org.mytpu.assistant.eval.EvalQuestion;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Внутренний API вопросов замера ассистента; закрыт {@link AssistantAdminKeyFilter} и проксируется шлюзом. */
@RestController
@RequestMapping("/admin/eval")
public class EvalAdminController {
    private final EvalQuestionStore store;
    private final EvalQuestionImporter importer;

    public EvalAdminController(EvalQuestionStore store, EvalQuestionImporter importer) {
        this.store = store;
        this.importer = importer;
    }

    @GetMapping("/questions")
    public EvalQuestionsResponse questions() {
        List<EvalQuestion> questions = store.list();
        return new EvalQuestionsResponse(questions, questions.size());
    }

    @PostMapping("/questions/import")
    public EvalImportResult importQuestions() {
        return importer.importBundled();
    }
}
