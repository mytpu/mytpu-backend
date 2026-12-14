package org.mytpu.gateway.integrations.auth;

import org.mytpu.gateway.runtime.Messages;
import org.mytpu.tool.api.CallContext;
import org.mytpu.tool.api.Classified;
import org.mytpu.tool.api.ErrorCode;
import org.mytpu.tool.api.Mask;
import org.mytpu.tool.api.Sensitivity;
import org.mytpu.tool.api.Tool;
import org.mytpu.tool.api.ToolAnswer;
import org.mytpu.tool.api.ToolDescriptor;
import org.mytpu.tool.api.ToolException;
import org.mytpu.tool.api.ToolResult;

/** Профиль вошедшего через ТПУ пользователя: {@code GET /v2/auth/user}. Личные поля — с классами и масками. */
final class AuthUserTool implements Tool<AuthUserTool.Input, AuthUserTool.Profile> {

    public record Input() {
    }

    public record Profile(
            @Classified(Sensitivity.PUBLIC) String userId,
            @Classified(Sensitivity.PUBLIC) String lichnostId,
            @Classified(value = Sensitivity.PERSONAL, mask = Mask.INITIALS) String fullName,
            @Classified(Sensitivity.SENSITIVE) String email
    ) {
        @Override
        public String toString() {
            return "Profile";
        }
    }

    private final TpuAuthClient client;
    private final Messages messages;
    private final ToolDescriptor descriptor = ToolDescriptor.read("auth_user", AuthIntegration.SCOPE)
            .input(Input.class).output(Profile.class)
            .sensitivity(Sensitivity.PERSONAL)
            .ratePerMinute(30)
            .build();

    AuthUserTool(TpuAuthClient client, Messages messages) {
        this.client = client;
        this.messages = messages;
    }

    @Override
    public ToolDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public ToolResult<Profile> call(CallContext context, Input input) {
        try {
            TpuAuthClient.Profile profile = client.profile();
            return ToolResult.ok(ToolAnswer.personal(
                    messages.text("auth_user.summary", profile.fullName()),
                    messages.text("auth_user.public_summary"),
                    new Profile(profile.userId(), profile.lichnostId(), profile.fullName(), profile.email())));
        } catch (TpuAuthClient.Failure failure) {
            throw new ToolException(ErrorCode.UPSTREAM_UNAVAILABLE,
                    messages.text("auth_user.error." + failure.getMessage()));
        }
    }
}
