package org.mytpu.assistant.eval.admin;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mytpu.assistant.errors.ChatErrorHandler;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class EvalRunAdminControllerTest {
    private final EvalRunManager manager = mock(EvalRunManager.class);
    private final ChatErrorHandler errors = mock(ChatErrorHandler.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new EvalRunAdminController(manager))
            .setControllerAdvice(new EvalAdminErrors(errors))
            .build();

    @Test
    void startsRunAsynchronouslyAndListsHistory() throws Exception {
        EvalRunStore.RunSummary running = summary(1L, "running");
        EvalRunStore.RunSummary done = summary(2L, "done");
        when(manager.start()).thenReturn(running);
        when(manager.list(20)).thenReturn(List.of(done, running));

        mvc.perform(post("/admin/eval/runs"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.status").value("running"));
        mvc.perform(get("/admin/eval/runs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].status").value("done"));
    }

    @Test
    void unknownRunIsNotFound() throws Exception {
        when(manager.detail(99L)).thenThrow(new EvalRunException(HttpStatus.NOT_FOUND, "eval_run_not_found"));
        when(errors.body("eval_run_not_found")).thenReturn(Map.of("error", "eval_run_not_found", "message", "—"));

        mvc.perform(get("/admin/eval/runs/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("eval_run_not_found"));
    }

    private static EvalRunStore.RunSummary summary(long id, String status) {
        return new EvalRunStore.RunSummary(id, Instant.parse("2026-12-16T10:00:00Z"), null, status, 100, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null);
    }
}
