package org.mytpu.assistant.eval.admin;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.mytpu.assistant.eval.EvalReport;

/** История прогонов замера ассистента в БД assistant ({@code assistant_eval_runs}). */
public interface EvalRunStore {
    long create(int total);

    void complete(long id, EvalReport report);

    void fail(long id, String errorCode);

    List<RunSummary> list(int limit);

    Optional<RunDetail> find(long id);

    record RunSummary(long id, Instant at, Instant finishedAt, String status, int total, Integer errors,
                      Double toolRate, Double argsRate, Double answerRate, Double directRate,
                      Double averageMillis, Long p95Millis, Boolean toolThresholdMet, Boolean answerThresholdMet,
                      Boolean directThresholdMet, Long promptTokens, Long completionTokens, Boolean costConfigured,
                      Double estimatedCost) {
    }

    record RunDetail(RunSummary summary, String errorCode, EvalReport report) {
    }
}
