package org.mytpu.gateway.academic;

import java.util.List;

import org.mytpu.gateway.runtime.Messages;
import org.mytpu.tool.api.Sensitivity;
import org.mytpu.tool.api.Integration;
import org.mytpu.tool.api.ScopeInfo;
import org.mytpu.tool.api.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile({"academic-mock", "academic-live"})
class AcademicMockIntegration implements Integration {
    static final String SCOPE = "academic.read";

    private final Messages messages;
    private final String titleKey;
    private final boolean live;
    private final List<Tool<?, ?>> tools;

    AcademicMockIntegration(Messages messages, Environment environment,
                            ObjectProvider<TpuAcademicClient> client, JsonMapper json,
                            @Value("${MYTPU_GATEWAY_ACADEMIC_MCP_CLIENT_ID:}") String appClientId) {
        this.messages = messages;
        this.live = environment.matchesProfiles("academic-live & !academic-mock");
        titleKey = live ? "scope.academic.read.title" : "integration.academic.mock.title";
        if (live) {
            if (appClientId == null || appClientId.isBlank()) {
                throw new IllegalStateException("Для academic-live нужен ID ключа приложения");
            }
            var academic = client.getObject();
            this.tools = List.of(new AcademicGradesTool(academic, appClientId, json, messages),
                    new AcademicAbsencesTool(academic, appClientId, json, messages));
        } else {
            this.tools = List.of();
        }
    }

    @Override
    public String id() {
        return "academic";
    }

    @Override
    public String title() {
        return messages.text(titleKey);
    }

    @Override
    public List<ScopeInfo> scopes() {
        return List.of(new ScopeInfo(SCOPE, messages.text("scope.academic.read.title"),
                messages.text("scope.academic.read.description")));
    }

    @Override
    public List<Tool<?, ?>> tools() {
        return tools;
    }

    @Override
    public List<FieldInfo> fields() {
        if (live) return List.of();
        return List.of(new FieldInfo("grades", Sensitivity.PERSONAL),
                new FieldInfo("absences", Sensitivity.PERSONAL));
    }
}
