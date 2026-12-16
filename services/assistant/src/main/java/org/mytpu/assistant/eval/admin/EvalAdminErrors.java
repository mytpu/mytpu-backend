package org.mytpu.assistant.eval.admin;

import java.util.Map;

import org.mytpu.assistant.errors.ChatErrorHandler;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Без БД вопросы замера недоступны: 503 JSON, чат и RAG-вкладка консоли продолжают работать. */
@RestControllerAdvice
public class EvalAdminErrors {
    private final ChatErrorHandler errors;

    public EvalAdminErrors(ChatErrorHandler errors) {
        this.errors = errors;
    }

    @ExceptionHandler(EvalStoreUnavailableException.class)
    public ResponseEntity<Map<String, String>> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(MediaType.APPLICATION_JSON)
                .body(errors.body("eval_unavailable"));
    }

    @ExceptionHandler(EvalRunException.class)
    public ResponseEntity<Map<String, String>> run(EvalRunException e) {
        return ResponseEntity.status(e.status())
                .contentType(MediaType.APPLICATION_JSON)
                .body(errors.body(e.code()));
    }
}
