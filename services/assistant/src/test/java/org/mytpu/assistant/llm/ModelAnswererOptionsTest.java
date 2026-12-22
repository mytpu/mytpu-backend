package org.mytpu.assistant.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mytpu.assistant.config.GatewayToolsProperties;
import org.mytpu.assistant.dto.Source;
import org.mytpu.assistant.tools.DirectResult;
import org.mytpu.assistant.tools.ToolAnswer;
import org.mytpu.assistant.verify.TemplateAnswers;
import org.springframework.context.support.ResourceBundleMessageSource;
import tools.jackson.databind.json.JsonMapper;

class ModelAnswererOptionsTest {

    @Test
    void propertiesDefaultTo45SecondsAndThinkingEnabled() {
        GatewayToolsProperties props = new GatewayToolsProperties("http://gateway:8080", "k", null, null, null, null);

        assertEquals(Duration.ofSeconds(45), props.modelTimeout());
        assertFalse(props.disableThinking());

        GatewayToolsProperties disabled = new GatewayToolsProperties(
                "http://gateway:8080", "k", Duration.ofSeconds(8), Duration.ofSeconds(30), null, true);
        assertEquals(Duration.ofSeconds(30), disabled.modelTimeout());
        assertTrue(disabled.disableThinking());
    }

    @Test
    void templateAnswersOmitModelHintFromCard() {
        ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
        messages.setBasename("messages");
        messages.setDefaultEncoding("UTF-8");
        TemplateAnswers templates = new TemplateAnswers(messages);
        JsonMapper mapper = JsonMapper.builder().build();
        var data = mapper.createObjectNode();
        var hit = data.putArray("hits").addObject();
        hit.put("title", "Отчисление");
        hit.put("url", "https://tpu.ru/student/dismissal");
        hit.put("excerpt", "Выдержка из документа.");
        data.put("found", true);
        ToolTrace trace = new ToolTrace();
        trace.record("docs_search", Map.of("query", "отчисление"),
                new ToolAnswer("Нашлось", data,
                        "Перескажи ответ своими словами только по выдержке и обязательно дай ссылку.",
                        true,
                        List.of(new Source("Отчисление", "https://tpu.ru/student/dismissal"))));

        DirectResult result = templates.fromData(trace);

        assertTrue(result.card().isPresent());
        assertNull(result.card().get().hint());
        assertEquals("docs_search", result.card().get().tool());
    }
}
