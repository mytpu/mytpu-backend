package org.mytpu.assistant.eval;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Чтение набора вопросов в JSONL: одна строка — один вопрос. */
public final class EvalQuestions {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private EvalQuestions() {
    }

    public static List<EvalQuestion> loadClasspath() {
        try (InputStream input = new ClassPathResource("eval/questions.jsonl").getInputStream();
             Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            return load(reader);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static List<EvalQuestion> load(Reader reader) {
        List<EvalQuestion> questions = new ArrayList<>();
        try (BufferedReader lines = new BufferedReader(reader)) {
            String line;
            int number = 0;
            while ((line = lines.readLine()) != null) {
                number++;
                if (!line.isBlank()) {
                    questions.add(parse(line, number));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return List.copyOf(questions);
    }

    private static EvalQuestion parse(String line, int number) {
        JsonNode node;
        try {
            node = JSON.readTree(line);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("eval/questions.jsonl:" + number + ": не JSON", e);
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException("eval/questions.jsonl:" + number + ": ожидался объект");
        }
        Map<String, String> args = new LinkedHashMap<>();
        JsonNode argsNode = node.path("args");
        if (argsNode.isObject()) {
            for (String name : argsNode.propertyNames()) {
                JsonNode value = argsNode.path(name);
                args.put(name, value.isString() ? value.asString() : value.toString());
            }
        }
        List<String> mustContain = new ArrayList<>();
        JsonNode facts = node.path("must_contain");
        if (facts.isArray()) {
            for (JsonNode fact : facts) {
                mustContain.add(fact.isString() ? fact.asString() : fact.toString());
            }
        }
        return new EvalQuestion(
                requiredText(node, "id", number),
                requiredText(node, "question", number),
                requiredText(node, "intent", number),
                optionalText(node, "tool"),
                args,
                mustContain,
                optionalText(node, "source"),
                node.path("direct_ok").asBoolean(false),
                optionalText(node, "trap"));
    }

    private static String requiredText(JsonNode node, String field, int number) {
        String value = optionalText(node, field);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("eval/questions.jsonl:" + number + ": нет поля " + field);
        }
        return value;
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }
}
