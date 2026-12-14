package org.mytpu.gateway.academic;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import org.mytpu.gateway.access.ApiClient;
import org.mytpu.gateway.access.McpKeyFilter;
import org.mytpu.gateway.catalog.IntegrationCatalog;
import org.mytpu.tool.api.Channel;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@Profile("academic-mock")
class AcademicMockController {
    private final AcademicSession session;
    private final IntegrationCatalog catalog;
    private final AcademicMockIntegration integration;
    private final AcademicMockData data;
    private final AcademicAudit audit;

    AcademicMockController(AcademicSession session, IntegrationCatalog catalog,
                           AcademicMockIntegration integration, AcademicMockData data, AcademicAudit audit) {
        this.catalog = catalog;
        this.integration = integration;
        this.session = session;
        this.data = data;
        this.audit = audit;
    }

    @GetMapping("/chat/academic/{resource}")
    ResponseEntity<?> read(@PathVariable String resource, HttpServletRequest request) {
        var caller = McpKeyFilter.caller(request);
        String requestId = UUID.randomUUID().toString();
        long start = System.nanoTime();
        ResponseEntity<?> response;
        try {
            response = readForCaller(resource, request, caller);
        } catch (RuntimeException failure) {
            audit.record(requestId, caller.id(), Channel.CHAT, "internal_error", start);
            throw failure;
        }
        String code = response.getBody() instanceof ErrorResponse error ? error.error() : null;
        audit.record(requestId, caller.id(), Channel.CHAT, code, start);
        return response;
    }

    private ResponseEntity<?> readForCaller(String resource, HttpServletRequest request, ApiClient caller) {
        if (!caller.hasChatServiceRole() || caller.hasConsoleRole() || !caller.scopes().contains(AcademicMockIntegration.SCOPE)) {
            return error(HttpStatus.FORBIDDEN, "academic_access_denied");
        }
        try {
            String owner = session.requireOwner(request);
            if (!AcademicMockData.RESOURCES.contains(resource)) {
                return error(HttpStatus.NOT_FOUND, "academic_resource_not_found");
            }
            if (!catalog.active(integration)) {
                return error(HttpStatus.SERVICE_UNAVAILABLE, "academic_unavailable");
            }
            JsonNode result = data.items(owner, resource);
            if (result.isMissingNode()) {
                return error(HttpStatus.FORBIDDEN, "academic_access_denied");
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(new AcademicMockData.Answer("mock", result));
        } catch (AcademicSession.Failure failure) {
            return error(failure.status, failure.getMessage());
        }
    }

    private static ResponseEntity<?> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(new ErrorResponse(code));
    }

    record ErrorResponse(String error) { }
}
