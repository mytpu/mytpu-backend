package org.mytpu.gateway.academic;

import java.util.List;

import org.mytpu.gateway.runtime.Messages;
import org.mytpu.tool.api.Sensitivity;
import org.mytpu.tool.api.Integration;
import org.mytpu.tool.api.ScopeInfo;
import org.mytpu.tool.api.Tool;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@Profile({"academic-mock", "academic-live"})
class AcademicMockIntegration implements Integration {
    static final String SCOPE = "academic.read";

    private final Messages messages;
    private final String titleKey;

    AcademicMockIntegration(Messages messages, Environment environment) {
        this.messages = messages;
        titleKey = environment.matchesProfiles("academic-live & !academic-mock")
                ? "scope.academic.read.title" : "integration.academic.mock.title";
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
        return List.of();
    }

    @Override
    public List<FieldInfo> fields() {
        return List.of(new FieldInfo("grades", Sensitivity.PERSONAL),
                new FieldInfo("absences", Sensitivity.PERSONAL));
    }
}
