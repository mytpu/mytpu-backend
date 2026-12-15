package org.mytpu.assistant.eval.admin;

/** БД вопросов замера не настроена или недоступна — API отвечает 503, чат при этом работает. */
public class EvalStoreUnavailableException extends RuntimeException {
    public EvalStoreUnavailableException() {
        super("eval store unavailable");
    }
}
