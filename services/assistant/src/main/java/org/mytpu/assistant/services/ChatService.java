package org.mytpu.assistant.services;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.mytpu.assistant.conversation.ConversationState;
import org.mytpu.assistant.conversation.ConversationStore;
import org.mytpu.assistant.conversation.HistoryRepository;
import org.mytpu.assistant.dto.ChatRequest;
import org.mytpu.assistant.dto.ChatResponse;
import org.mytpu.assistant.dto.DeltaEvent;
import org.mytpu.assistant.dto.DoneEvent;
import org.mytpu.assistant.dto.MetaEvent;
import org.mytpu.assistant.dto.StatusEvent;
import org.mytpu.assistant.errors.ChatException;
import org.mytpu.assistant.llm.ModelPath;
import org.mytpu.assistant.llm.TokenUsage;
import org.mytpu.assistant.normalize.QueryNormalizer;
import org.mytpu.assistant.router.Intent;
import org.mytpu.assistant.router.IntentRouter;
import org.mytpu.assistant.router.Route;
import org.mytpu.assistant.tools.DirectAnswerer;
import org.mytpu.assistant.tools.DirectResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Чат: нормализация → маршрутизатор → прямой путь без модели или путь с моделью и проверкой ответа (docs/LLM.md,
 * specs/assistant/spec.md). Ответ модели проверяется до отправки, поэтому в потоке он приходит одним {@code delta}
 * после событий {@code status}; прямой путь и шаблоны — так же.
 */
@Service
public class ChatService {
    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private final StreamErrors errors;
    private final QueryNormalizer normalizer;
    private final IntentRouter router;
    private final ConversationStore conversationStore;
    private final DirectAnswerer directAnswerer;
    private final ModelPath modelPath;
    private final HistoryRepository historyRepository;

    /** Фактический вызов инструмента за вопрос — для профиля {@code eval}. */
    public record ObservedCall(String tool, Map<String, Object> arguments) {
        public ObservedCall {
            arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        }
    }

    /** Ответ вопроса и данные для замера качества (профиль {@code eval}). */
    public record AnswerTrace(ChatResponse response, Route route, String outcome,
                              List<ObservedCall> calls, TokenUsage usage) {
        public AnswerTrace {
            calls = calls == null ? List.of() : List.copyOf(calls);
            usage = usage == null ? TokenUsage.ZERO : usage;
        }
    }

    private record Answered(DirectResult result, String outcome, List<ObservedCall> calls, TokenUsage usage) {
    }

    public ChatService(StreamErrors errors, QueryNormalizer normalizer, IntentRouter router,
                       ConversationStore conversationStore, DirectAnswerer directAnswerer, ModelPath modelPath,
                       HistoryRepository historyRepository) {
        this.errors = errors;
        this.normalizer = normalizer;
        this.router = router;
        this.conversationStore = conversationStore;
        this.directAnswerer = directAnswerer;
        this.modelPath = modelPath;
        this.historyRepository = historyRepository;
    }

    /** Вопрос, разобранный до вызова инструментов и модели. */
    private record Turn(ConversationStore.Key conversation, String requestId, String message, ConversationState state, Route route,
                        long startedAt) {
    }

    public ChatResponse chat(ChatRequest chatRequest, Runnable finished) {
        return chat(chatRequest, null, finished);
    }

    public ChatResponse chat(ChatRequest chatRequest, String owner, Runnable finished) {
        try {
            Turn turn = turn(chatRequest, owner);
            Answered answered = answer(turn);
            return response(turn, answered);
        } catch (ChatException e) {
            if (e.status().is4xxClientError()) {
                throw e;
            }
            throw errors.exception(e);
        } catch (RuntimeException e) {
            throw errors.exception(e);
        } finally {
            finished.run();
        }
    }

    /** Тот же ответ, что {@link #chat}, плюс инструменты, исход и токены — только для профиля {@code eval}. */
    public AnswerTrace trace(ChatRequest chatRequest) {
        try {
            Turn turn = turn(chatRequest, null);
            Answered answered = answer(turn);
            return new AnswerTrace(response(turn, answered), turn.route(), answered.outcome(), answered.calls(),
                    answered.usage());
        } catch (ChatException e) {
            if (e.status().is4xxClientError()) {
                throw e;
            }
            throw errors.exception(e);
        } catch (RuntimeException e) {
            throw errors.exception(e);
        }
    }

    public Flux<ServerSentEvent<?>> streamChat(ChatRequest chatRequest) {
        return streamChat(chatRequest, null);
    }

    public Flux<ServerSentEvent<?>> streamChat(ChatRequest chatRequest, String owner) {
        Turn turn = turn(chatRequest, owner);
        String messageId = UUID.randomUUID().toString();
        Flux<ServerSentEvent<?>> head = Flux.just(
                sse("meta", new MetaEvent(turn.conversation().id(), messageId, turn.requestId())),
                sse("status", new StatusEvent("thinking",
                        turn.route().isDirectEligible() ? "Ищу информацию" : "Думаю")));
        Flux<ServerSentEvent<?>> body = Mono.fromCallable(() -> answer(turn).result())
                .subscribeOn(Schedulers.boundedElastic())
                .flatMapIterable(ChatService::answerEvents)
                .onErrorResume(errors::events);
        return Flux.concat(head, body);
    }

    private Turn turn(ChatRequest request, String owner) {
        var snapshot = conversationStore.begin(owner, request.conversationId());
        ConversationState state = snapshot.state();
        Route route = router.route(normalizer.normalize(request.message()), state.slots());
        return new Turn(snapshot.key(), UUID.randomUUID().toString(), request.message(), state, route,
                System.currentTimeMillis());
    }

    private Answered answer(Turn turn) {
        DirectResult result;
        String outcome;
        List<ObservedCall> calls;
        TokenUsage usage = TokenUsage.ZERO;
        if (turn.route().isDirectEligible()) {
            result = directAnswerer.answer(turn.route());
            outcome = "direct";
            calls = directCalls(turn.route(), result);
        } else {
            ModelPath.Outcome model = modelPath.answer(turn.message(), turn.state().messages(), turn.state().slots(),
                    turn.route());
            result = model.result();
            outcome = model.kind();
            calls = model.calls().stream()
                    .map(call -> new ObservedCall(call.tool(), call.arguments()))
                    .toList();
            usage = model.usage();
        }
        save(turn, result.message());
        String tool = turn.route().tools().isEmpty() ? "none" : turn.route().tools().getFirst();
        log.info("chat request={} intent={} tool={} outcome={} duration={}ms", turn.requestId(), turn.route().intent(),
                tool, outcome, System.currentTimeMillis() - turn.startedAt());
        return new Answered(result, outcome, calls, usage);
    }

    private static ChatResponse response(Turn turn, Answered answered) {
        return new ChatResponse(answered.result().message(), turn.conversation().id(), answered.result().sources());
    }

    /**
     * Прямой путь: если был вызов инструмента, в ответе есть карточка с его именем; аргументы — тот же query
     * из слотов, что передаёт {@link DirectAnswerer} (с тем же ограничением длины).
     */
    private static List<ObservedCall> directCalls(Route route, DirectResult result) {
        if (result.card().isEmpty()) {
            return List.of();
        }
        String query = route.slots().getOrDefault("query", "");
        if (query.length() > 100) {
            query = query.substring(0, 100);
        }
        return List.of(new ObservedCall(result.card().get().tool(), Map.of("query", query)));
    }

    private void save(Turn turn, String answer) {
        Map<String, String> slots = new HashMap<>(turn.route().slots());
        if (turn.route().intent() != Intent.CLARIFY) {
            // Уточняющий вопрос ждёт ответа только на следующем ходу.
            slots.put("await", "");
        }
        conversationStore.append(turn.conversation(), state -> state
                .withSlots(slots)
                .withMessage("user", turn.message())
                .withMessage("assistant", answer));
        if (turn.conversation().owner() == null) {
            historyRepository.save(turn.conversation().id(), turn.requestId(), "user", turn.message());
            historyRepository.save(turn.conversation().id(), UUID.randomUUID().toString(), "assistant", answer);
        }
    }

    private static List<ServerSentEvent<?>> answerEvents(DirectResult result) {
        List<ServerSentEvent<?>> events = new ArrayList<>();
        result.card().ifPresent(card -> events.add(sse("card", card)));
        if (!result.sources().isEmpty()) {
            events.add(sse("sources", result.sources()));
        }
        events.add(sse("delta", new DeltaEvent(result.message())));
        events.add(sse("done", new DoneEvent("stop")));
        return events;
    }

    private static <T> ServerSentEvent<T> sse(String event, T data) {
        return ServerSentEvent.<T>builder().event(event).data(data).build();
    }
}
