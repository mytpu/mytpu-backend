package org.mytpu.tool.api;

/** Состояние интеграции для каталога и консоли. */
public record HealthStatus(State status, String message) {

    public enum State {
        UP,
        DEGRADED,
        DOWN,
        /** Не хватает секретов или настроек — инструменты интеграции не публикуются. */
        NOT_CONFIGURED
    }

    public static HealthStatus up() {
        return new HealthStatus(State.UP, null);
    }

    public static HealthStatus degraded(String message) {
        return new HealthStatus(State.DEGRADED, message);
    }

    public static HealthStatus notConfigured(String message) {
        return new HealthStatus(State.NOT_CONFIGURED, message);
    }

    public static HealthStatus down(String message) {
        return new HealthStatus(State.DOWN, message);
    }
}
