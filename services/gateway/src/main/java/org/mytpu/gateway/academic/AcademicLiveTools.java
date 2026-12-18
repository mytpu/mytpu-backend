package org.mytpu.gateway.academic;

import jakarta.servlet.http.HttpServletRequest;
import org.mytpu.gateway.runtime.Messages;
import org.mytpu.tool.api.ErrorCode;
import org.mytpu.tool.api.ToolException;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Общее для учебных инструментов academic-live: текущий запрос, разбор ответа и понятные ошибки. */
final class AcademicLiveTools {
    private AcademicLiveTools() {
    }

    static HttpServletRequest currentRequest() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servlet ? servlet.getRequest() : null;
    }

    static <T> T parse(JsonMapper json, JsonNode items, Class<T> type) {
        if (items == null || !items.isArray()) {
            throw new ToolException(ErrorCode.UPSTREAM_ERROR, "Ответ учебного API имеет неожиданный формат");
        }
        try {
            return json.treeToValue(items, type);
        } catch (RuntimeException failure) {
            throw new ToolException(ErrorCode.UPSTREAM_ERROR, "Ответ учебного API имеет неожиданный формат");
        }
    }

    /** Коды {@link AcademicSession.Failure} — в понятную ошибку инструмента; текст внешнего сервиса не выходит наружу. */
    static ToolException failure(AcademicSession.Failure failure, Messages messages, String tool) {
        String code = failure.getMessage() == null ? "academic_unavailable" : failure.getMessage();
        ErrorCode error = switch (code) {
            case "invalid_arguments" -> ErrorCode.INVALID_ARGUMENTS;
            case "rate_limited" -> ErrorCode.RATE_LIMITED;
            case "academic_timeout" -> ErrorCode.UPSTREAM_TIMEOUT;
            case "session_required", "session_application_mismatch", "academic_access_denied" ->
                    ErrorCode.TOOL_NOT_ALLOWED;
            default -> ErrorCode.UPSTREAM_UNAVAILABLE;
        };
        return new ToolException(error, messages.text(tool + ".error." + code));
    }

    static ToolException sessionRequired(Messages messages, String tool) {
        return new ToolException(ErrorCode.TOOL_NOT_ALLOWED, messages.text(tool + ".error.session_required"));
    }
}
