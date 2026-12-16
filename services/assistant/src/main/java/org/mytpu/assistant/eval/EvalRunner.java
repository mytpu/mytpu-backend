package org.mytpu.assistant.eval;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Профиль {@code eval}: прогнать набор вопросов ({@code eval/questions.jsonl}) через тот же путь, что и чат,
 * напечатать метрики и выйти (specs/assistant/spec.md, шаг 11). Нужны живые ml-server и gateway: профиль
 * проверяет реальные инструменты, модель, задержку и токены.
 */
@Component
@Profile("eval")
public class EvalRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);

    private final EvalEngine engine;

    public EvalRunner(EvalEngine engine) {
        this.engine = engine;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<EvalQuestion> questions = EvalQuestions.loadClasspath();
        EvalReport report = engine.run(questions);
        logReport(report);
    }

    private static void logReport(EvalReport report) {
        log.info("Замер ассистента: вопросов {}, ошибок {}, инструмент {}/{} ({}%), аргументы {}/{} ({}%), "
                        + "ответ по данным {}/{} ({}%), без модели {}/{} ({}%), задержка средняя {} мс, p95 {} мс",
                report.total(), report.errors(),
                report.toolCorrect(), report.total(), percent(report.toolRate()),
                report.argsCorrect(), report.argsChecked(), percent(report.argsRate()),
                report.answerCorrect(), report.answerChecked(), percent(report.answerRate()),
                report.direct(), report.total(), percent(report.directRate()),
                String.format(Locale.ROOT, "%.1f", report.averageMillis()), report.p95Millis());
        log.info("Токены: вход {}, выход {}; стоимость: {}", report.promptTokens(), report.completionTokens(),
                report.costConfigured()
                        ? String.format(Locale.ROOT, "%.6f (по тарифу из настроек)", report.estimatedCost())
                        : "не задана (тариф не указан)");
        log.info("Пороги выкладки: инструмент ≥ 90% — {}, ответ по данным ≥ 95% — {}, без модели ≥ 40% — {}",
                passed(report.toolThresholdMet()), passed(report.answerThresholdMet()),
                passed(report.directThresholdMet()));
        for (EvalReport.Row row : report.rows()) {
            List<String> failures = new ArrayList<>();
            if (row.error() != null) {
                failures.add("ошибка " + row.error());
            }
            if (!row.toolCorrect()) {
                failures.add("инструмент");
            }
            if (row.argsChecked() && !row.argsCorrect()) {
                failures.add("аргументы");
            }
            if (row.answerChecked() && !row.answerCorrect()) {
                failures.add("ответ");
            }
            if (!failures.isEmpty()) {
                log.info("Промах {}: {}; ожидаемый инструмент {}, исход {}, вызваны {}",
                        row.question().id(), String.join(", ", failures), row.question().tool(), row.outcome(),
                        row.calls().stream().map(EvalAttempt.ToolCall::tool).toList());
            }
        }
    }

    private static String percent(double value) {
        return String.format(Locale.ROOT, "%.1f", value * 100);
    }

    private static String passed(boolean value) {
        return value ? "пройден" : "не пройден";
    }

}
