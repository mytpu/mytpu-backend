package org.mytpu.assistant.eval.admin;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class JdbcEvalQuestionStoreTest {
    @Test
    void withoutDatabaseUrlAnswersUnavailable() {
        EvalDatabase database = new EvalDatabase("", "assistant", "");
        JdbcEvalQuestionStore store = new JdbcEvalQuestionStore(database, JsonMapper.builder().build());
        JdbcEvalRunStore runs = new JdbcEvalRunStore(database, JsonMapper.builder().build());

        assertThatThrownBy(store::list).isInstanceOf(EvalStoreUnavailableException.class);
        assertThatThrownBy(store::count).isInstanceOf(EvalStoreUnavailableException.class);
        assertThatThrownBy(() -> store.insertMissing(List.of())).isInstanceOf(EvalStoreUnavailableException.class);
        assertThatThrownBy(() -> runs.list(10)).isInstanceOf(EvalStoreUnavailableException.class);
        assertThatThrownBy(() -> runs.create(1)).isInstanceOf(EvalStoreUnavailableException.class);
    }
}
