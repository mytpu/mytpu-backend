package org.mytpu.gateway.academic;

import java.time.Duration;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import org.mytpu.gateway.runtime.Messages;
import org.mytpu.tool.api.CallContext;
import org.mytpu.tool.api.Classified;
import org.mytpu.tool.api.Sensitivity;
import org.mytpu.tool.api.Tool;
import org.mytpu.tool.api.ToolAnswer;
import org.mytpu.tool.api.ToolDescriptor;
import org.mytpu.tool.api.ToolResult;
import tools.jackson.databind.json.JsonMapper;

/** {@code academic_grades}: оценки вошедшего пользователя по дисциплинам ТПУ. */
final class AcademicGradesTool implements Tool<AcademicGradesTool.Input, AcademicGradesTool.Grades> {
    static final String NAME = "academic_grades";

    private final TpuAcademicClient client;
    private final String appClientId;
    private final JsonMapper json;
    private final Messages messages;
    private final ToolDescriptor descriptor = ToolDescriptor.read(NAME, AcademicMockIntegration.SCOPE)
            .input(Input.class)
            .output(Grades.class)
            .sensitivity(Sensitivity.PERSONAL)
            .timeout(Duration.ofSeconds(15))
            .build();

    AcademicGradesTool(TpuAcademicClient client, String appClientId, JsonMapper json, Messages messages) {
        this.client = client;
        this.appClientId = appClientId;
        this.json = json;
        this.messages = messages;
    }

    public record Input() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Grade(
            @Classified(Sensitivity.PERSONAL) String subject,
            @Classified(Sensitivity.PERSONAL) Integer score,
            @Classified(Sensitivity.PERSONAL) Integer maxScore,
            @Classified(Sensitivity.PERSONAL) String kind) {
    }

    public record Grades(@Classified(Sensitivity.PERSONAL) List<Grade> grades) {
    }

    @Override
    public ToolDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public ToolResult<Grades> call(CallContext context, Input input) {
        HttpServletRequest request = AcademicLiveTools.currentRequest();
        if (request == null) {
            throw AcademicLiveTools.sessionRequired(messages, NAME);
        }
        try {
            var answer = client.read(request, "grades", appClientId);
            Grade[] parsed = AcademicLiveTools.parse(json, answer.items(), Grade[].class);
            List<Grade> grades = List.of(parsed);
            return ToolResult.ok(ToolAnswer.personal(
                    messages.text(NAME + ".summary", grades.size()),
                    messages.text(NAME + ".public_summary"),
                    new Grades(grades)));
        } catch (AcademicSession.Failure failure) {
            throw AcademicLiveTools.failure(failure, messages, NAME);
        }
    }
}
