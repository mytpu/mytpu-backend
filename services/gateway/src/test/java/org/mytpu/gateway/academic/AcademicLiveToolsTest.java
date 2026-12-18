package org.mytpu.gateway.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mytpu.gateway.runtime.Messages;
import org.mytpu.tool.api.CallContext;
import org.mytpu.tool.api.Channel;
import org.mytpu.tool.api.ErrorCode;
import org.mytpu.tool.api.Kind;
import org.mytpu.tool.api.Sensitivity;
import org.mytpu.tool.api.ToolException;
import org.mytpu.tool.api.ToolResult;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Новые учебные инструменты academic-live отдают только свои поля и понятные ошибки. */
class AcademicLiveToolsTest {
    private static final String SESSION = "a".repeat(43);
    private final JsonMapper json = JsonMapper.builder().build();

    @AfterEach
    void cleanup() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void gradesToolReturnsOnlyGradeFields() throws Exception {
        TpuAcademicClient client = mock(TpuAcademicClient.class);
        JsonNode items = json.readTree("""
                [{"subject":"Математика","score":80,"maxScore":100,"kind":"Экзамен"},
                 {"subject":"Физика"}]
                """);
        when(client.read(any(), eq("grades"), eq("app"))).thenReturn(new AcademicMockData.Answer("tpu", items));
        var tool = new AcademicGradesTool(client, "app", json, messages());
        useSession();

        ToolResult<AcademicGradesTool.Grades> result = tool.call(context(), new AcademicGradesTool.Input());

        assertThat(result).isInstanceOf(ToolResult.Ok.class);
        var answer = ((ToolResult.Ok<AcademicGradesTool.Grades>) result).answer();
        assertThat(answer.data().grades()).hasSize(2);
        assertThat(answer.data().grades().getFirst().subject()).isEqualTo("Математика");
        assertThat(answer.data().grades().getFirst().score()).isEqualTo(80);
        assertThat(answer.data().grades().getFirst().kind()).isEqualTo("Экзамен");
        assertThat(answer.data().grades().get(1).score()).isNull();
        assertThat(answer.summary()).isEqualTo("Дисциплин с оценками: 2");
        assertThat(answer.publicSummary()).isEqualTo("Оценки получены");
        JsonNode serialized = json.valueToTree(answer.data()).get("grades");
        assertThat(serialized.get(0).propertyNames()).containsExactly("subject", "score", "maxScore", "kind");
        assertThat(serialized.get(1).propertyNames()).containsExactly("subject");
        assertThat(tool.descriptor().name()).isEqualTo("academic_grades");
        assertThat(tool.descriptor().scope()).isEqualTo("academic.read");
        assertThat(tool.descriptor().kind()).isEqualTo(Kind.READ);
        assertThat(tool.descriptor().sensitivity()).isEqualTo(Sensitivity.PERSONAL);
    }

    @Test
    void absencesToolReturnsOnlyAbsenceFields() throws Exception {
        TpuAcademicClient client = mock(TpuAcademicClient.class);
        JsonNode items = json.readTree("""
                [{"subject":"История","absence":2,"absenceAll":32,"kind":"Зачёт"}]
                """);
        when(client.read(any(), eq("absences"), eq("app"))).thenReturn(new AcademicMockData.Answer("tpu", items));
        var tool = new AcademicAbsencesTool(client, "app", json, messages());
        useSession();

        ToolResult<AcademicAbsencesTool.Absences> result = tool.call(context(), new AcademicAbsencesTool.Input());

        assertThat(result).isInstanceOf(ToolResult.Ok.class);
        var answer = ((ToolResult.Ok<AcademicAbsencesTool.Absences>) result).answer();
        assertThat(answer.data().absences()).hasSize(1);
        assertThat(answer.data().absences().getFirst().absence()).isEqualTo(2);
        assertThat(answer.data().absences().getFirst().absenceAll()).isEqualTo(32);
        assertThat(answer.data().absences().getFirst().kind()).isEqualTo("Зачёт");
        assertThat(answer.summary()).isEqualTo("Дисциплин с пропусками: 1");
        assertThat(answer.publicSummary()).isEqualTo("Пропуски получены");
    }

    @Test
    void missingSessionIsAClearToolError() {
        var tool = new AcademicGradesTool(mock(TpuAcademicClient.class), "app", json, messages());

        assertThatThrownBy(() -> tool.call(context(), new AcademicGradesTool.Input()))
                .isInstanceOf(ToolException.class)
                .hasMessage("Нужна активная сессия входа через ТПУ.")
                .satisfies(error -> assertThat(((ToolException) error).code()).isEqualTo(ErrorCode.TOOL_NOT_ALLOWED));
    }

    @Test
    void upstreamFailureIsMappedWithoutRawDetails() {
        TpuAcademicClient client = mock(TpuAcademicClient.class);
        when(client.read(any(), eq("absences"), eq("app")))
                .thenThrow(new AcademicSession.Failure(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                        "academic_unavailable"));
        var tool = new AcademicAbsencesTool(client, "app", json, messages());
        useSession();

        assertThatThrownBy(() -> tool.call(context(), new AcademicAbsencesTool.Input()))
                .isInstanceOf(ToolException.class)
                .hasMessage("Учебные данные ТПУ временно недоступны.")
                .satisfies(error -> assertThat(((ToolException) error).code())
                        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE));
    }

    private void useSession() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-MyTPU-Session", SESSION);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static CallContext context() {
        return new CallContext("309258", null, "test-client", Channel.MCP, Set.of("academic.read"), "req-1");
    }

    private static Messages messages() {
        var source = new StaticMessageSource();
        var ru = java.util.Locale.forLanguageTag("ru");
        source.addMessage("academic_grades.summary", ru, "Дисциплин с оценками: {0}");
        source.addMessage("academic_grades.public_summary", ru, "Оценки получены");
        source.addMessage("academic_absences.summary", ru, "Дисциплин с пропусками: {0}");
        source.addMessage("academic_absences.public_summary", ru, "Пропуски получены");
        for (String tool : new String[]{"academic_grades", "academic_absences"}) {
            source.addMessage(tool + ".error.session_required", ru, "Нужна активная сессия входа через ТПУ.");
            source.addMessage(tool + ".error.academic_unavailable", ru, "Учебные данные ТПУ временно недоступны.");
            source.addMessage(tool + ".error.academic_timeout", ru,
                    "Учебные данные ТПУ не ответили вовремя. Повторите чуть позже.");
        }
        return new Messages(source);
    }
}
