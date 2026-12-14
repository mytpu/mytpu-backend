package org.mytpu.assistant.eval;

import java.util.List;
import java.util.Map;

/** Вопрос эталонного набора (eval/questions.jsonl, specs/assistant/spec.md, шаг 11). */
public record EvalQuestion(
        String id,
        String question,
        String intent,
        String tool,
        Map<String, String> args,
        List<String> mustContain,
        String source,
        boolean directOk,
        String trap
) {
    public EvalQuestion {
        args = args == null ? Map.of() : Map.copyOf(args);
        mustContain = mustContain == null ? List.of() : List.copyOf(mustContain);
    }
}
