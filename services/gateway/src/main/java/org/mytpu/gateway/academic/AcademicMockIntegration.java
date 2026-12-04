package org.mytpu.gateway.academic;

import java.util.List;

import org.mytpu.gateway.runtime.Messages;
import org.mytpu.tool.api.Integration;
import org.mytpu.tool.api.ScopeInfo;
import org.mytpu.tool.api.Tool;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("academic-mock")
class AcademicMockIntegration implements Integration {
    static final String SCOPE = "academic.read";

    private final Messages messages;

    AcademicMockIntegration(Messages messages) {
        this.messages = messages;
    }

    @Override
    public String id() {
        return "academic";
    }

    @Override
    public String title() {
        return messages.text("integration.academic.mock.title");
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
}
