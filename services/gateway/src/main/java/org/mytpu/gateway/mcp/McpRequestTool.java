package org.mytpu.gateway.mcp;

import jakarta.servlet.http.HttpServletRequest;
import org.mytpu.tool.api.CallContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Инструмент со своей проверкой полномочий, связанных с текущим HTTP-запросом. */
public interface McpRequestTool {
    String name();

    ObjectNode entry(HttpServletRequest request);

    ObjectNode call(HttpServletRequest request, JsonNode arguments, CallContext context);
}
