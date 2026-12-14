package org.mytpu.assistant.llm;

/** Текст ответа модели и потраченные токены (specs/assistant/spec.md, шаг 11). */
public record ModelReply(String text, TokenUsage usage) {
    public ModelReply {
        usage = usage == null ? TokenUsage.ZERO : usage;
    }
}
