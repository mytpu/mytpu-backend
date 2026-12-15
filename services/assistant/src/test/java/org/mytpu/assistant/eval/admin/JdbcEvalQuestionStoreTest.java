package org.mytpu.assistant.eval.admin;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class JdbcEvalQuestionStoreTest {
    @Test
    void withoutDatabaseUrlAnswersUnavailable() {
        JdbcEvalQuestionStore store = new JdbcEvalQuestionStore("", "assistant", "",
                JsonMapper.builder().build());

        assertThatThrownBy(store::list).isInstanceOf(EvalStoreUnavailableException.class);
        assertThatThrownBy(store::count).isInstanceOf(EvalStoreUnavailableException.class);
        assertThatThrownBy(() -> store.insertMissing(List.of())).isInstanceOf(EvalStoreUnavailableException.class);
    }
}
