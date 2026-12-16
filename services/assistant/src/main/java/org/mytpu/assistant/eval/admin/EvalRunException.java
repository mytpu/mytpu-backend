package org.mytpu.assistant.eval.admin;

import org.springframework.http.HttpStatus;

/** Ошибка запуска или чтения прогона замера с HTTP-статусом и кодом текста. */
public class EvalRunException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public EvalRunException(HttpStatus status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
