package org.mytpu.gateway.integrations.auth;

import java.util.List;

import org.mytpu.gateway.runtime.Messages;
import org.mytpu.tool.api.Integration;
import org.mytpu.tool.api.ScopeInfo;
import org.mytpu.tool.api.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * API авторизации ТПУ ({@code api.tpu.ru}, группа {@code auth}). Инструмент один — профиль вошедшего пользователя:
 * oauth/token — механика входа, агенту не нужна. Без секретов сервис виден в консоли как «нужен ключ».
 */
@Component
public class AuthIntegration implements Integration {
    static final String SCOPE = "auth.read";

    private final List<Tool<?, ?>> tools;
    private final Messages messages;

    public AuthIntegration(Messages messages, JsonMapper json,
                           @Value("${GATEWAY_IDENTITY_URL:}") String identityUrl,
                           @Value("${tpu_auth_api_key:}") String apiKey,
                           @Value("${tpu_credentials_key:}") String serviceKey) {
        this.messages = messages;
        this.tools = List.of(new AuthUserTool(new TpuAuthClient(identityUrl, apiKey, serviceKey, json), messages));
    }

    @Override
    public String id() {
        return "auth";
    }

    @Override
    public String title() {
        return messages.text("integration.auth.title");
    }

    @Override
    public List<ScopeInfo> scopes() {
        return List.of(new ScopeInfo(SCOPE, messages.text("scope.auth.read.title"), messages.text("scope.auth.read.description")));
    }

    @Override
    public List<String> requiredSecrets() {
        return List.of("tpu_auth_api_key", "tpu_credentials_key");
    }

    @Override
    public List<Tool<?, ?>> tools() {
        return tools;
    }
}
