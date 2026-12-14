package org.mytpu.assistant.eval;

import java.util.List;
import java.util.Map;

/** Результат прогона одного вопроса: ответ, исход, фактические вызовы инструментов, токены и время. */
public record EvalAttempt(
        String answer,
        String outcome,
        List<ToolCall> calls,
        int promptTokens,
        int completionTokens,
        long durationMillis,
        String error
) {
    public record ToolCall(String tool, Map<String, Object> arguments) {
        public ToolCall {
            arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        }
    }

    public EvalAttempt {
        outcome = outcome == null ? "error" : outcome;
        calls = calls == null ? List.of() : List.copyOf(calls);
        promptTokens = Math.max(0, promptTokens);
        completionTokens = Math.max(0, completionTokens);
        durationMillis = Math.max(0, durationMillis);
    }

    public static EvalAttempt error(String error, long durationMillis) {
        return new EvalAttempt(null, "error", List.of(), 0, 0, durationMillis, error);
    }
}
