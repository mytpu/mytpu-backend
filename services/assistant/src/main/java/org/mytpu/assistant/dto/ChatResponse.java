package org.mytpu.assistant.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

public record ChatResponse(String message, String conversationId,
                           @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Source> sources) {
    public ChatResponse {
        sources = sources == null ? List.of() : List.copyOf(sources);
    }
}
