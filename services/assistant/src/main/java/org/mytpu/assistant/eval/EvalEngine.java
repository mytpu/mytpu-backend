package org.mytpu.assistant.eval;

import java.util.ArrayList;
import java.util.List;

import org.mytpu.assistant.dto.ChatRequest;
import org.mytpu.assistant.errors.ChatException;
import org.mytpu.assistant.services.ChatService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Прогон вопросов замера через тот же путь, что и чат: CLI-профиль и консольный запуск. */
@Service
public class EvalEngine {
    private final ChatService chat;
    private final double promptPricePerMillion;
    private final double completionPricePerMillion;

    public EvalEngine(ChatService chat,
                      @Value("${mytpu.assistant.eval.prompt-price-per-million:0}") double promptPricePerMillion,
                      @Value("${mytpu.assistant.eval.completion-price-per-million:0}") double completionPricePerMillion) {
        this.chat = chat;
        this.promptPricePerMillion = promptPricePerMillion;
        this.completionPricePerMillion = completionPricePerMillion;
    }

    public EvalReport run(List<EvalQuestion> questions) {
        List<EvalAttempt> attempts = new ArrayList<>(questions.size());
        for (EvalQuestion question : questions) {
            long started = System.nanoTime();
            try {
                ChatService.AnswerTrace trace = chat.trace(new ChatRequest(question.question()));
                attempts.add(new EvalAttempt(trace.response().message(), trace.outcome(),
                        trace.calls().stream()
                                .map(call -> new EvalAttempt.ToolCall(call.tool(), call.arguments()))
                                .toList(),
                        trace.usage().promptTokens(), trace.usage().completionTokens(), elapsedMillis(started), null));
            } catch (ChatException e) {
                attempts.add(EvalAttempt.error(e.code(), elapsedMillis(started)));
            } catch (RuntimeException e) {
                attempts.add(EvalAttempt.error(e.getClass().getSimpleName(), elapsedMillis(started)));
            }
        }
        return EvalScorer.score(questions, attempts, promptPricePerMillion, completionPricePerMillion);
    }

    private static long elapsedMillis(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }
}
