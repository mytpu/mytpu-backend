package org.mytpu.gateway.academic;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import jakarta.servlet.http.HttpServletRequest;
import org.mytpu.gateway.access.ApiClient;
import org.mytpu.gateway.access.McpKeyFilter;
import org.mytpu.gateway.catalog.IntegrationCatalog;
import org.mytpu.gateway.mcp.McpRequestTool;
import org.mytpu.gateway.runtime.ClientRateLimit;
import org.mytpu.gateway.runtime.GatewayControl;
import org.mytpu.gateway.runtime.Messages;
import org.mytpu.tool.api.CallContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Component
@Profile("academic-mock")
class AcademicMcpTool implements McpRequestTool {
    static final String NAME = "academic_read";

    private final String appClientId;
    private final AcademicSession session;
    private final AcademicMockData data;
    private final AcademicMockIntegration integration;
    private final IntegrationCatalog catalog;
    private final GatewayControl control;
    private final ClientRateLimit limits;
    private final Messages messages;
    private final AcademicAudit audit;

    AcademicMcpTool(@Value("${mytpu.gateway.academic.mcp-client-id:${MYTPU_GATEWAY_ACADEMIC_MCP_CLIENT_ID:}}") String appClientId,
                    AcademicSession session, AcademicMockData data, AcademicMockIntegration integration,
                    IntegrationCatalog catalog, GatewayControl control, ClientRateLimit limits, Messages messages,
                    AcademicAudit audit) {
        this.appClientId = appClientId;
        this.session = session;
        this.data = data;
        this.integration = integration;
        this.catalog = catalog;
        this.control = control;
        this.limits = limits;
        this.messages = messages;
        this.audit = audit;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public ObjectNode entry(HttpServletRequest request) {
        if (!permitted(request) || !limits.allow(appClientId)) {
            return null;
        }
        try {
            session.requireOwner(request, appClientId);
        } catch (AcademicSession.Failure failure) {
            return null;
        }

        var entry = JsonNodeFactory.instance.objectNode().put("name", NAME)
                .put("description", messages.text("academic_read.description"));
        var schema = entry.putObject("inputSchema").put("type", "object").put("additionalProperties", false);
        schema.putArray("required").add("resource");
        var properties = schema.putObject("properties");
        var resources = properties.putObject("resource").put("type", "string").putArray("enum");
        AcademicMockData.RESOURCES.forEach(resources::add);
        properties.putObject("date").put("type", "string").put("format", "date");
        entry.putObject("annotations").put("readOnlyHint", true);
        return entry;
    }

    @Override
    public ObjectNode call(HttpServletRequest request, JsonNode arguments, CallContext context) {
        long start = System.nanoTime();
        ObjectNode response;
        try {
            response = read(request, arguments);
        } catch (RuntimeException failure) {
            audit.record(context.requestId(), context.clientId(), context.channel(), "internal_error", start);
            throw failure;
        }
        audit.record(context.requestId(), context.clientId(), context.channel(),
                response.path("structuredContent").path("error").asText(null), start);
        return response;
    }

    private ObjectNode read(HttpServletRequest request, JsonNode arguments) {
        if (!permitted(request)) {
            return error("academic_access_denied");
        }
        if (!limits.allow(appClientId)) {
            return error("rate_limited");
        }
        try {
            String owner = session.requireOwner(request, appClientId);
            String resource = arguments == null ? "" : arguments.path("resource").asText("");
            if (!validArguments(arguments, resource)) {
                return error("invalid_arguments");
            }
            JsonNode items = data.items(owner, resource);
            if (items.isMissingNode()) {
                return error("academic_access_denied");
            }
            var result = result(false, messages.text("academic_read.mock"));
            result.putObject("structuredContent").put("source", "mock").set("items", items);
            return result;
        } catch (AcademicSession.Failure failure) {
            return error(failure.getMessage());
        }
    }

    private boolean permitted(HttpServletRequest request) {
        return request.isSecure()
                && request.getAttribute(McpKeyFilter.CLIENT_ATTRIBUTE) instanceof ApiClient client
                && !appClientId.isBlank() && appClientId.equals(client.id())
                && client.kind() == ApiClient.Kind.SERVER && !client.hasChatServiceRole() && !client.hasConsoleRole()
                && client.scopes().contains(AcademicMockIntegration.SCOPE)
                && !client.deniedTools().contains(NAME) && !client.deniedFields().containsKey(NAME)
                && control.mode() != GatewayControl.Mode.INTERNAL_ONLY && control.toolEnabled(NAME)
                && catalog.active(integration);
    }

    private static boolean validArguments(JsonNode arguments, String resource) {
        if (arguments == null || !arguments.isObject() || !AcademicMockData.RESOURCES.contains(resource)) return false;
        if (arguments.size() == 1) return true;
        if (!"schedule".equals(resource) || arguments.size() != 2 || !arguments.has("date")) return false;
        JsonNode date = arguments.path("date");
        if (!date.isString()) return false;
        try {
            LocalDate.parse(date.asText());
        } catch (DateTimeParseException failure) {
            return false;
        }
        return true;
    }

    private ObjectNode error(String code) {
        String message = messages.text("academic_read.error." + code);
        var result = result(true, message);
        result.putObject("structuredContent").put("error", code);
        return result;
    }

    private static ObjectNode result(boolean error, String text) {
        var result = JsonNodeFactory.instance.objectNode().put("isError", error);
        result.putArray("content").addObject().put("type", "text").put("text", text);
        return result;
    }
}
