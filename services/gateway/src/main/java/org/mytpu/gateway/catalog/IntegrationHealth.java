package org.mytpu.gateway.catalog;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

import org.mytpu.tool.api.ErrorCode;
import org.mytpu.tool.api.HealthStatus;
import org.mytpu.tool.api.ToolResult;
import org.springframework.stereotype.Component;

/**
 * Короткая память об ошибках upstream для каталога: несколько подряд идущих сбоев переводят интеграцию
 * в DEGRADED/DOWN, успешный вызов возвращает UP. Данные только в памяти и не заменяют проверку health().
 */
@Component
public class IntegrationHealth {
    private static final int DEGRADED_AFTER = 3;
    private static final int DOWN_AFTER = 5;
    private static final long WINDOW_NANOS = Duration.ofMinutes(2).toNanos();
    private final ConcurrentHashMap<String, Failures> failures = new ConcurrentHashMap<>();

    public void record(String integrationId, ToolResult<?> result) {
        if (integrationId == null || integrationId.isBlank() || result == null) return;
        if (result instanceof ToolResult.Failed<?> failed && upstream(failed.code())) {
            failures.compute(integrationId, (id, current) -> {
                long now = System.nanoTime();
                if (current == null || now - current.lastFailureNanos() > WINDOW_NANOS) {
                    return new Failures(1, now);
                }
                return new Failures(current.count() + 1, now);
            });
        } else if (result instanceof ToolResult.Ok<?> || result instanceof ToolResult.NeedsChoice<?>) {
            failures.remove(integrationId);
        }
    }

    public HealthStatus combine(String integrationId, HealthStatus base) {
        Failures current = failures.get(integrationId);
        if (current == null) return base;
        if (System.nanoTime() - current.lastFailureNanos() > WINDOW_NANOS) {
            failures.remove(integrationId, current);
            return base;
        }
        HealthStatus observed = current.count() >= DOWN_AFTER ? HealthStatus.down("ошибки upstream")
                : current.count() >= DEGRADED_AFTER ? HealthStatus.degraded("ошибки upstream") : HealthStatus.up();
        return worse(base, observed);
    }

    private static boolean upstream(ErrorCode code) {
        return code == ErrorCode.UPSTREAM_UNAVAILABLE || code == ErrorCode.UPSTREAM_TIMEOUT
                || code == ErrorCode.UPSTREAM_ERROR;
    }

    private static HealthStatus worse(HealthStatus left, HealthStatus right) {
        return severity(right.status()) > severity(left.status()) ? right : left;
    }

    private static int severity(HealthStatus.State status) {
        return switch (status) {
            case DOWN -> 4;
            case DEGRADED -> 3;
            case NOT_CONFIGURED -> 2;
            case UP -> 1;
        };
    }

    private record Failures(int count, long lastFailureNanos) {}
}
