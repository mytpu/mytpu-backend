package org.mytpu.gateway.academic;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import org.mytpu.gateway.access.ApiClient;
import org.mytpu.gateway.access.McpKeyFilter;
import org.mytpu.gateway.catalog.IntegrationCatalog;
import org.mytpu.gateway.runtime.GatewayControl;
import org.mytpu.tool.api.Channel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("academic-live & !academic-mock")
class AcademicLiveController {
    private final String appClientId;
    private final TpuAcademicClient client;
    private final AcademicAudit audit;
    private final AcademicMockIntegration integration;
    private final IntegrationCatalog catalog;
    private final GatewayControl control;

    AcademicLiveController(@Value("${MYTPU_GATEWAY_ACADEMIC_MCP_CLIENT_ID:}") String appClientId,
                           TpuAcademicClient client, AcademicAudit audit,
                           AcademicMockIntegration integration, IntegrationCatalog catalog,
                           GatewayControl control) {
        if (appClientId.isBlank()) throw new IllegalStateException("Для academic-live нужен ID ключа приложения");
        this.appClientId = appClientId;
        this.client = client;
        this.audit = audit;
        this.integration = integration;
        this.catalog = catalog;
        this.control = control;
    }

    @GetMapping("/app/academic/{resource}")
    ResponseEntity<?> read(@PathVariable String resource, HttpServletRequest request) {
        ApiClient caller = McpKeyFilter.caller(request);
        String requestId = UUID.randomUUID().toString();
        long start = System.nanoTime();
        String error = "internal_error";
        try {
            check(request, caller);
            Object answer = "discipline".equals(resource)
                    ? client.readDiscipline(request, caller.id())
                    : client.read(request, resource, caller.id());
            error = null;
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(answer);
        } catch (AcademicSession.Failure failure) {
            error = failure.getMessage();
            return ResponseEntity.status(failure.status).cacheControl(CacheControl.noStore())
                    .body(new AcademicMockController.ErrorResponse(error));
        } finally {
            Channel channel = request.getHeader("X-MyTPU-Session") == null ? Channel.WEB : Channel.MOBILE;
            audit.record(requestId, caller.id(), channel, error, start);
        }
    }

    private void check(HttpServletRequest request, ApiClient caller) {
        if (!request.isSecure() || !appClientId.equals(caller.id()) || caller.kind() != ApiClient.Kind.SERVER
                || caller.hasChatServiceRole() || caller.hasConsoleRole()
                || !caller.scopes().contains(AcademicMockIntegration.SCOPE)
                || caller.deniedTools().contains(AcademicMcpTool.NAME)
                || caller.deniedFields().containsKey(AcademicMcpTool.NAME)) {
            throw new AcademicSession.Failure(HttpStatus.FORBIDDEN, "academic_access_denied");
        }
        if (control.mode() == GatewayControl.Mode.INTERNAL_ONLY || !control.toolEnabled(AcademicMcpTool.NAME)
                || !catalog.active(integration)) {
            throw new AcademicSession.Failure(HttpStatus.SERVICE_UNAVAILABLE, "academic_unavailable");
        }
    }
}
