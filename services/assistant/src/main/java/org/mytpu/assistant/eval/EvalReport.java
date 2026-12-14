package org.mytpu.assistant.eval;

import java.util.List;

/** Отчёт замера: доли, задержка, токены, пороги и признаки по каждому вопросу. */
public record EvalReport(
        List<Row> rows,
        int total,
        int errors,
        int toolCorrect,
        double toolRate,
        int argsChecked,
        int argsCorrect,
        double argsRate,
        int answerChecked,
        int answerCorrect,
        double answerRate,
        int direct,
        double directRate,
        int expectedDirect,
        long promptTokens,
        long completionTokens,
        boolean costConfigured,
        double estimatedCost,
        double averageMillis,
        long p95Millis,
        boolean toolThresholdMet,
        boolean answerThresholdMet,
        boolean directThresholdMet
) {
    public record Row(
            EvalQuestion question,
            String answer,
            String outcome,
            List<EvalAttempt.ToolCall> calls,
            boolean toolCorrect,
            boolean argsChecked,
            boolean argsCorrect,
            boolean answerChecked,
            boolean answerCorrect,
            boolean direct,
            int promptTokens,
            int completionTokens,
            long durationMillis,
            String error
    ) {
        public Row {
            calls = calls == null ? List.of() : List.copyOf(calls);
        }
    }
}
