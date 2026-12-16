package org.mytpu.assistant.eval.admin;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.mytpu.assistant.eval.EvalEngine;
import org.mytpu.assistant.eval.EvalQuestion;
import org.mytpu.assistant.eval.EvalReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Запуск замера из консоли: вопросы берутся из БД, прогон идёт в фоне через {@link EvalEngine}, в истории остаются
 * сводка и полный отчёт. Одновременно идёт не больше одного прогона; ответ POST не ждёт модели.
 */
@Component
public class EvalRunManager implements DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(EvalRunManager.class);
    private static final int MAX_LIST = 50;

    private final EvalQuestionStore questions;
    private final EvalRunStore runs;
    private final EvalEngine engine;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("assistant-eval-", 0).factory());
    private Long activeRun;

    public EvalRunManager(EvalQuestionStore questions, EvalRunStore runs, EvalEngine engine) {
        this.questions = questions;
        this.runs = runs;
        this.engine = engine;
    }

    public synchronized EvalRunStore.RunSummary start() {
        if (activeRun != null) {
            throw new EvalRunException(HttpStatus.CONFLICT, "eval_run_in_progress");
        }
        List<EvalQuestion> set = questions.list();
        if (set.isEmpty()) {
            throw new EvalRunException(HttpStatus.BAD_REQUEST, "eval_empty");
        }
        long id = runs.create(set.size());
        activeRun = id;
        try {
            executor.submit(() -> execute(id, set));
        } catch (RuntimeException e) {
            activeRun = null;
            try {
                runs.fail(id, "start_failed");
            } catch (RuntimeException ignored) {
                // запись уже могла не создаться; главное — не оставить активный прогон
            }
            throw new EvalRunException(HttpStatus.SERVICE_UNAVAILABLE, "eval_start_failed");
        }
        return summary(id).orElseThrow(() -> new EvalRunException(HttpStatus.SERVICE_UNAVAILABLE, "eval_unavailable"));
    }

    public List<EvalRunStore.RunSummary> list(int limit) {
        return runs.list(Math.max(1, Math.min(limit, MAX_LIST)));
    }

    public EvalRunStore.RunDetail detail(long id) {
        return runs.find(id).orElseThrow(() -> new EvalRunException(HttpStatus.NOT_FOUND, "eval_run_not_found"));
    }

    private Optional<EvalRunStore.RunSummary> summary(long id) {
        return runs.find(id).map(EvalRunStore.RunDetail::summary);
    }

    private void execute(long id, List<EvalQuestion> set) {
        try {
            EvalReport report = engine.run(set);
            runs.complete(id, report);
        } catch (RuntimeException e) {
            log.warn("Замер ассистента {} не завершён: {}", id, e.getClass().getSimpleName());
            try {
                runs.fail(id, e.getClass().getSimpleName());
            } catch (RuntimeException fail) {
                log.warn("Не удалось записать ошибку замера {}: {}", id, fail.getClass().getSimpleName());
            }
        } finally {
            synchronized (this) {
                if (activeRun != null && activeRun == id) {
                    activeRun = null;
                }
            }
        }
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }
}
