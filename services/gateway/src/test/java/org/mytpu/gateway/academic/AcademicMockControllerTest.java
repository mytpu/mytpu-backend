package org.mytpu.gateway.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mytpu.gateway.access.ApiClient;
import org.mytpu.gateway.access.ApiClientStore;
import org.mytpu.gateway.access.ApiKeyCallerResolver;
import org.mytpu.gateway.access.AuthFailureLimiter;
import org.mytpu.gateway.access.ClientAddress;
import org.mytpu.gateway.access.DecoyGroups;
import org.mytpu.gateway.access.DevCallerResolver;
import org.mytpu.gateway.access.GeoPolicy;
import org.mytpu.gateway.access.KeyEvents;
import org.mytpu.gateway.access.KeyLookup;
import org.mytpu.gateway.access.KeyNetworkWatch;
import org.mytpu.gateway.access.McpKeyFilter;
import org.mytpu.gateway.catalog.IntegrationCatalog;
import org.mytpu.gateway.mcp.InputSchemas;
import org.mytpu.gateway.mcp.McpEndpoint;
import org.mytpu.gateway.mcp.McpProtocol;
import org.mytpu.gateway.mcp.McpResults;
import org.mytpu.gateway.runtime.ClientRateLimit;
import org.mytpu.gateway.runtime.GatewayControl;
import org.mytpu.gateway.runtime.Messages;
import org.mytpu.gateway.runtime.ToolExecutor;
import org.mytpu.gateway.runtime.ToolRegistry;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

class AcademicMockControllerTest {
    private static final String WEB = "a".repeat(43);
    private static final String MOBILE = "b".repeat(43);
    private static final String APP_KEY = "mtpu_" + "x".repeat(43);
    private static final String OTHER_KEY = "mtpu_" + "y".repeat(43);
    private HttpServer identity;
    private AcademicMockController controller;
    private MockMvc mcp;
    private ApiClientStore keyStore;
    private volatile boolean mobileRevoked;
    private volatile int identityStatus = 200;
    private volatile String sessionApp = "cli_demo";

    @BeforeEach
    void startIdentity() throws Exception {
        identity = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        identity.createContext("/api/auth/session", exchange -> {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                String owner = null;
                if (("Bearer " + MOBILE).equals(headers.getFirst("Authorization")) && !mobileRevoked) {
                    owner = "demo-student-2";
                } else if (("__Host-mytpu_session=" + WEB).equals(headers.getFirst("Cookie"))) {
                    owner = "demo-student";
                }
                byte[] body = owner == null ? new byte[0]
                        : ("{\"id\":\"" + owner + "\",\"applicationId\":\"" + sessionApp + "\"}")
                                .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(identityStatus != 200 ? identityStatus : owner == null ? 401 : 200,
                        body.length == 0 ? -1 : body.length);
                if (body.length > 0) {
                    exchange.getResponseBody().write(body);
                }
            }
        });
        identity.start();
        JsonMapper json = JsonMapper.builder().build();
        var session = new AcademicSession("http://127.0.0.1:" + identity.getAddress().getPort(), json);
        var catalog = mock(IntegrationCatalog.class);
        var integration = mock(AcademicMockIntegration.class);
        when(catalog.active(integration)).thenReturn(true);
        var data = new AcademicMockData(json);
        var audit = new AcademicAudit(mock(org.mytpu.gateway.runtime.AuditLog.class));
        controller = new AcademicMockController(session, catalog, integration, data, audit);
        var messageSource = new StaticMessageSource();
        messageSource.setUseCodeAsDefaultMessage(true);
        var messages = new Messages(messageSource);
        GatewayControl control = mock(GatewayControl.class);
        when(control.mode()).thenReturn(GatewayControl.Mode.NORMAL);
        when(control.toolEnabled("academic_read")).thenReturn(true);
        var tool = new AcademicMcpTool("cli_demo", session, data, integration, catalog, control,
                new ClientRateLimit(100), messages, audit);
        var protocol = new McpProtocol(mock(ToolExecutor.class), mock(ToolRegistry.class), mock(InputSchemas.class), new McpResults(json),
                messages, List.of(tool), "test");
        keyStore = mock(ApiClientStore.class);
        when(keyStore.lookup(APP_KEY)).thenReturn(foundClient("cli_demo"));
        when(keyStore.lookup(OTHER_KEY)).thenReturn(foundClient("cli_other"));
        var addresses = mock(ClientAddress.class);
        when(addresses.of(org.mockito.ArgumentMatchers.any())).thenReturn(java.net.InetAddress.getLoopbackAddress());
        var filter = new McpKeyFilter(keyStore, mock(AuthFailureLimiter.class), addresses, mock(KeyEvents.class),
                mock(KeyNetworkWatch.class), mock(GeoPolicy.class), messages, json, mock(DecoyGroups.class), "");
        var resolver = new ApiKeyCallerResolver(new DevCallerResolver(false),
                new org.mytpu.gateway.access.UserSession("", json));
        mcp = MockMvcBuilders.standaloneSetup(new McpEndpoint(protocol, resolver, json, messages, List.of(), 65536), controller)
                .addFilters(new AcademicTlsFilter(true, "none", new MockEnvironment()), filter).build();
    }

    @AfterEach
    void stopIdentity() {
        identity.stop(0);
    }

    @Test
    void confirmsSessionOwnerAndIgnoresCallerSuppliedIdentity() {
        var web = request("academic.read");
        web.setCookies(new Cookie("__Host-mytpu_session", WEB));
        web.setParameter("studentId", "demo-student-2");
        web.addHeader("X-User-Id", "demo-student-2");

        var first = controller.read("grades", web);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getHeaders().getCacheControl()).isEqualTo("no-store");
        var grades = (AcademicMockData.Answer) first.getBody();
        assertThat(grades.source()).isEqualTo("mock");
        assertThat(grades.items().get(0).path("score").asInt()).isEqualTo(86);

        var second = (AcademicMockData.Answer) controller.read("grades", mobile()).getBody();
        assertThat(second.items().get(0).path("score").asInt()).isEqualTo(72);
        var schedule = (AcademicMockData.Answer) controller.read("schedule", web).getBody();
        assertThat(schedule.items().get(0).path("dayOfWeek").asText()).isEqualTo("MONDAY");
        var attendance = (AcademicMockData.Answer) controller.read("attendance", mobile()).getBody();
        assertThat(attendance.items().isArray()).isTrue();
        assertThat(attendance.items().isEmpty()).isTrue();
        var absences = (AcademicMockData.Answer) controller.read("absences", web).getBody();
        assertThat(absences.items()).isEqualTo(json().readTree("""
                [{"subject":"Математический анализ","absence":2,"absenceAll":4,"kind":"Экзамен"}]
                """));
    }

    @Test
    void separatesMissingSessionRevocationAndIdentityFailure() {
        assertThat(controller.read("grades", request("academic.read")).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.read("grades", mobile()).getStatusCode()).isEqualTo(HttpStatus.OK);
        mobileRevoked = true;
        assertThat(controller.read("grades", mobile()).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        identityStatus = 502;
        assertThat(controller.read("grades", mobile()).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void genericSchedulePermissionDoesNotGrantAcademicAccess() {
        var web = request("rasp.read");
        web.setCookies(new Cookie("__Host-mytpu_session", WEB));
        assertThat(controller.read("grades", web).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(controller.read("profile", mobile()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }


    @Test
    void servesGradesThroughHttpMapping() throws Exception {
        var request = mobile();
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        var response = mvc.perform(MockMvcRequestBuilders.get("/chat/academic/grades")
                .requestAttr(McpKeyFilter.CLIENT_ATTRIBUTE, request.getAttribute(McpKeyFilter.CLIENT_ATTRIBUTE))
                .header("X-MyTPU-Session", MOBILE)).andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("\"source\":\"mock\"", "\"score\":72");
    }

    @Test
    void mcpSharesApplicationKeyAndSelectsRecordsByVerifiedSession() throws Exception {
        var alice = mcpCall(WEB, "cli_demo", true, "{\"resource\":\"grades\"}", true);
        var boris = mcpCall(MOBILE, "cli_demo", true, "{\"resource\":\"grades\"}", false);
        assertThat(alice.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(alice.getContentAsString()).contains("\"score\":86").doesNotContain("\"score\":72");
        assertThat(boris.getContentAsString()).contains("\"score\":72").doesNotContain("\"score\":86");
        var absences = mcpCall(WEB, "cli_demo", true, "{\"resource\":\"absences\"}", true);
        assertThat(absences.getContentAsString()).contains("\"absence\":2", "\"absenceAll\":4")
                .doesNotContain("\"score\"");
        assertThat(mcpCall(null, "cli_demo", true, "{\"resource\":\"grades\"}", false)
                .getContentAsString()).contains("session_required");
        assertThat(mcpCall(MOBILE, "cli_other", true, "{\"resource\":\"grades\"}", false)
                .getContentAsString()).contains("academic_access_denied");

        sessionApp = "cli_other";
        assertThat(mcpCall(MOBILE, "cli_demo", true, "{\"resource\":\"grades\"}", false)
                .getContentAsString()).contains("session_application_mismatch");
        sessionApp = "cli_demo";
        assertThat(mcpCall(WEB, "cli_demo", true, "{\"resource\":\"grades\",\"studentId\":\"demo-student-2\"}", true)
                .getContentAsString()).contains("invalid_arguments").doesNotContain("\"score\":72");
        assertThat(mcpCall(WEB, "cli_demo", true, "{\"resource\":\"schedule\",\"date\":\"2026-12-14\"}", true)
                .getContentAsString()).contains("\"source\":\"mock\"", "\"dayOfWeek\":\"MONDAY\"");
        assertThat(mcpCall(WEB, "cli_demo", true, "{\"resource\":\"schedule\",\"date\":\"2026-02-30\"}", true)
                .getContentAsString()).contains("invalid_arguments");
        assertThat(mcpCall(WEB, "cli_demo", true, "{\"resource\":\"grades\",\"date\":\"2026-12-14\"}", true)
                .getContentAsString()).contains("invalid_arguments");
        when(keyStore.lookup(APP_KEY)).thenReturn(new KeyLookup(KeyLookup.Status.NOT_FOUND, null));
        assertThat(mcpCall(MOBILE, "cli_demo", true, "{\"resource\":\"grades\"}", false).getStatus()).isEqualTo(401);
    }

    @Test
    void refusesPlaintextEvenWithForwardedProtoHeader() throws Exception {
        var response = mcpCall(MOBILE, "cli_demo", false, "{\"resource\":\"grades\"}", false);
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("https_required");
        var internal = mcp.perform(MockMvcRequestBuilders.get("/chat/academic/schedule")
                .header("X-Forwarded-Proto", "https")).andReturn().getResponse();
        assertThat(internal.getStatus()).isEqualTo(403);
        assertThat(internal.getContentAsString()).contains("https_required");
    }

    private org.springframework.mock.web.MockHttpServletResponse mcpCall(
            String token, String clientId, boolean https, String arguments, boolean browser) throws Exception {
        var request = MockMvcRequestBuilders.post("/mcp").secure(https)
                .header("X-Forwarded-Proto", "https")
                .header("Authorization", "Bearer " + ("cli_demo".equals(clientId) ? APP_KEY : OTHER_KEY))
                .contentType("application/json")
                .content("""
                        {"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"academic_read","arguments":%s}}
                        """.formatted(arguments));
        if (token != null) {
            if (browser) {
                request.cookie(new Cookie("__Host-mytpu_session", token));
            } else {
                request.header("X-MyTPU-Session", token);
            }
        }
        return mcp.perform(request).andReturn().getResponse();
    }

    private static KeyLookup foundClient(String clientId) {
        var client = new ApiClient(clientId, "local", "test", Set.of("academic.read"), Set.of(),
                Set.of(), Map.of(), Map.of(), true, true, null, ApiClient.Kind.SERVER, List.of(),
                null, false, ApiClient.GeoPolicy.ANY, null);
        return new KeyLookup(KeyLookup.Status.FOUND, client);
    }

    private static MockHttpServletRequest mobile() {
        var request = request("academic.read");
        request.addHeader("X-MyTPU-Session", MOBILE);
        return request;
    }

    private static MockHttpServletRequest request(String scope) {
        var request = new MockHttpServletRequest();
        var caller = new ApiClient("local", "local", "test", Set.of(scope), Set.of(ApiClient.CHAT_SERVICE),
                Set.of(), Map.of(), Map.of(), true, true, null, ApiClient.Kind.SERVER, List.of(),
                null, false, ApiClient.GeoPolicy.ANY, null);
        request.setAttribute(McpKeyFilter.CLIENT_ATTRIBUTE, caller);
        return request;
    }

    private static JsonMapper json() {
        return JsonMapper.builder().build();
    }
}
