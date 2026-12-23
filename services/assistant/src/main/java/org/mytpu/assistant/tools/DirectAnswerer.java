package org.mytpu.assistant.tools;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.mytpu.assistant.dto.CardEvent;
import org.mytpu.assistant.dto.Source;
import org.mytpu.assistant.router.Intent;
import org.mytpu.assistant.router.RaspQuery;
import org.mytpu.assistant.router.Route;
import org.mytpu.assistant.verify.AnswerVerifier;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Прямой ответ на вопросы без обращения к языковой модели (specs/assistant/spec.md, шаг 8).
 * Отвечает шаблонами из messages.properties либо вызывает инструмент шлюза (rasp_find).
 */
@Component
public class DirectAnswerer {
    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final Logger log = LoggerFactory.getLogger(DirectAnswerer.class);
    private static final int DOCS_EXCERPT_CHARS = 1200;

    private final GatewayToolsClient toolsClient;
    private final MessageSource messages;

    public DirectAnswerer(GatewayToolsClient toolsClient, MessageSource messages) {
        this.toolsClient = toolsClient;
        this.messages = messages;
    }

    public DirectResult answer(Route route) {
        if (route.intent() == Intent.GREETING) {
            String def = "Здравствуйте! Я цифровой помощник Томского политехнического университета.";
            String text = messages.getMessage("chat.direct.greeting", null, def, RU);
            return DirectResult.textOnly(text);
        }

        if (route.intent() == Intent.OTHER) {
            String def = "Я отвечаю только на вопросы об учебе и жизни в Томском политехническом университете.";
            String text = messages.getMessage("chat.direct.other", null, def, RU);
            return DirectResult.textOnly(text);
        }

        if (route.intent() == Intent.CLARIFY) {
            String def = "Уточните группу или фамилию преподавателя — и я найду расписание.";
            String text = messages.getMessage("chat.direct.schedule_clarify", null, def, RU);
            return DirectResult.textOnly(text);
        }

        if (route.intent() == Intent.ROOM_WHERE || route.intent() == Intent.SCHEDULE) {
            String query = route.slots().getOrDefault("query", "");
            if (query.length() > 100) {
                query = query.substring(0, 100);
            }
            ToolAnswer answer = inBuilding(toolsClient.call("rasp_find", Map.of("query", query)), route);
            // Адрес объекта — в документах, а не в расписании. Для расписания добираем документы,
            // только если расписание ничего не нашло (например, «где посмотреть расписание»).
            ToolAnswer docs = route.intent() == Intent.ROOM_WHERE || !answer.found()
                    ? docs(query)
                    : null;

            StringBuilder sb = new StringBuilder();
            if (answer.found() || docs == null || !docs.found()) {
                sb.append(answer.summary());
                if (!answer.sources().isEmpty()) {
                    String more = messages.getMessage("chat.direct.more", null, "Подробнее:", RU);
                    sb.append("\n\n").append(more);
                    for (Source source : answer.sources()) {
                        sb.append("\n• ").append(source.title()).append(": ").append(source.url());
                    }
                }
            }
            if (docs != null && docs.found()) {
                if (sb.length() > 0) {
                    sb.append("\n\n");
                }
                sb.append(docsText(docs));
            }

            CardEvent card = new CardEvent("rasp_find", answer.summary(), answer.data(), answer.hint());
            List<Source> sources = answer.sources();
            if (docs != null && docs.found()) {
                sources = java.util.stream.Stream.concat(sources.stream(), docs.sources().stream()).toList();
            }
            return new DirectResult(sb.toString(), Optional.of(card), sources);
        }

        throw new IllegalArgumentException("Прямой путь не поддерживается для намерения " + route.intent());
    }

    /**
     * Аудитория с корпусом: поиск расписания ищет по номеру аудитории во всех корпусах (см. RaspQuery), поэтому здесь
     * остаются только места нужного корпуса. Ничего не осталось — ответ как есть (похожие аудитории других корпусов).
     */
    private ToolAnswer inBuilding(ToolAnswer answer, Route route) {
        String building = route.slots().get("building");
        if (route.intent() != Intent.ROOM_WHERE || building == null) {
            return answer;
        }
        // Только корпус: из списка «корпус и все его аудитории» — сам корпус
        boolean roomAsked = route.slots().containsKey("room");
        String buildingName = RaspQuery.building(building);
        List<Source> matched = answer.sources().stream()
                .filter(s -> roomAsked ? RaspQuery.inBuilding(s.title(), building) : s.title().startsWith(buildingName))
                .toList();
        if (matched.isEmpty()) {
            return answer;
        }
        String names = matched.stream().map(Source::title).collect(Collectors.joining("; "));
        String summary = messages.getMessage("chat.direct.room_found", new Object[] {names}, names, RU);
        return new ToolAnswer(summary, answer.data(), answer.hint(), true, matched);
    }

    private ToolAnswer docs(String query) {
        if (query.isBlank()) {
            return null;
        }
        try {
            return toolsClient.call("docs_search", Map.of("query", query));
        } catch (ToolUnavailable e) {
            log.info("docs_search outcome={} direct fallback skipped", e.code());
            return null;
        }
    }

    private String docsText(ToolAnswer docs) {
        JsonNode top = docs.data().path("hits").path(0);
        String title = top.path("title").asText("");
        String section = top.path("section").asText("");
        String url = top.path("url").asText("");
        String excerpt = top.path("excerpt").asText("").strip();
        if (excerpt.length() > DOCS_EXCERPT_CHARS) {
            excerpt = excerpt.substring(0, DOCS_EXCERPT_CHARS).strip() + "…";
        }
        String place = section.isBlank() ? title : title + " › " + section;
        boolean hasLink = !url.isBlank() && AnswerVerifier.isTpu(url);
        if (hasLink) {
            return messages.getMessage("chat.template.docs",
                    new Object[] {excerpt, place, url}, "", RU);
        }
        return messages.getMessage("chat.template.docs_no_link",
                new Object[] {excerpt, place}, "", RU);
    }
}
