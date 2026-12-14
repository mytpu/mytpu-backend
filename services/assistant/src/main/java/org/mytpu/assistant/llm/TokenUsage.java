package org.mytpu.assistant.llm;

/**
 * Токены модели за один вопрос (sum по всем шагам цикла «модель → инструмент → модель»).
 * Spring AI складывает usage ответов в {@code ToolCallingAdvisor}; нули — usage не пришёл.
 */
public record TokenUsage(int promptTokens, int completionTokens) {
    public static final TokenUsage ZERO = new TokenUsage(0, 0);

    public TokenUsage {
        promptTokens = Math.max(0, promptTokens);
        completionTokens = Math.max(0, completionTokens);
    }

    public int totalTokens() {
        return promptTokens + completionTokens;
    }
}
