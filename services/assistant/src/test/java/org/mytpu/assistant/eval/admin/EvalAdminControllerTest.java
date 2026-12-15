package org.mytpu.assistant.eval.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.mytpu.assistant.errors.ChatErrorHandler;
import org.mytpu.assistant.eval.EvalQuestion;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class EvalAdminControllerTest {
    private final MemoryStore store = new MemoryStore();
    private final EvalQuestionImporter importer = new EvalQuestionImporter(store);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new EvalAdminController(store, importer)).build();

    @Test
    void importsHundredQuestionsAndRepeatedImportAddsNothing() throws Exception {
        mvc.perform(get("/admin/eval/questions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));

        mvc.perform(post("/admin/eval/questions/import"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(100))
                .andExpect(jsonPath("$.total").value(100));

        mvc.perform(post("/admin/eval/questions/import"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(0))
                .andExpect(jsonPath("$.total").value(100));

        mvc.perform(get("/admin/eval/questions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(100))
                .andExpect(jsonPath("$.questions.length()").value(100))
                .andExpect(jsonPath("$.questions[0].id").value("q001"))
                .andExpect(jsonPath("$.questions[0].tool").value("docs_search"))
                .andExpect(jsonPath("$.questions[0].args.query").value("справка об обучении"))
                .andExpect(jsonPath("$.questions[0].mustContain").isArray());

        assertThat(store.rows.keySet()).hasSize(100);
        assertThat(store.rows.keySet()).doesNotHaveDuplicates();
        assertThat(store.list()).extracting(EvalQuestion::id).isSorted();
    }

    @Test
    void withoutDatabaseReturnsServiceUnavailable() throws Exception {
        EvalQuestionStore unavailable = new EvalQuestionStore() {
            @Override
            public List<EvalQuestion> list() {
                throw new EvalStoreUnavailableException();
            }

            @Override
            public int count() {
                throw new EvalStoreUnavailableException();
            }

            @Override
            public int insertMissing(List<EvalQuestion> questions) {
                throw new EvalStoreUnavailableException();
            }
        };
        ChatErrorHandler errors = mock(ChatErrorHandler.class);
        when(errors.body("eval_unavailable")).thenReturn(Map.of("error", "eval_unavailable", "message", "—"));
        MockMvc broken = MockMvcBuilders.standaloneSetup(
                        new EvalAdminController(unavailable, new EvalQuestionImporter(unavailable)))
                .setControllerAdvice(new EvalAdminErrors(errors))
                .build();

        broken.perform(get("/admin/eval/questions"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("eval_unavailable"));
        broken.perform(post("/admin/eval/questions/import"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("eval_unavailable"));
    }

    /** Имитация таблицы с первичным ключом id: повторный импорт ничего не добавляет. */
    private static final class MemoryStore implements EvalQuestionStore {
        private final Map<String, EvalQuestion> rows = new TreeMap<>();

        @Override
        public List<EvalQuestion> list() {
            return List.copyOf(rows.values());
        }

        @Override
        public int count() {
            return rows.size();
        }

        @Override
        public int insertMissing(List<EvalQuestion> questions) {
            int added = 0;
            for (EvalQuestion question : questions) {
                if (rows.putIfAbsent(question.id(), question) == null) {
                    added++;
                }
            }
            return added;
        }
    }
}
