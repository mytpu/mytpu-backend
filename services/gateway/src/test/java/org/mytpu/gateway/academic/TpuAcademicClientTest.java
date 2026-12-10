package org.mytpu.gateway.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.Map;

import org.mytpu.gateway.runtime.ClientRateLimit;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

class TpuAcademicClientTest {
    private static final String CONTRACT = """
            {
              "profile":{"ownerId":"/owner","studentId":"/student","semester":"/semester","scheduleRequest":"/group"},
              "grades":{"items":"/data","fields":{"subject":"/name","score":"/points","maxScore":"/limit"}},
              "attendance":{"items":"/data","fields":{"date":"/day","subject":"/name","status":"/flag"},
                            "statusValues":{"P":"present"}},
              "schedule":{"items":"/data","fields":{"start":"/begin","end":"/finish","subject":"/name","room":"/room"}}
            }
            """;
    private static final URI IDENTITY = URI.create("https://identity.example.test/internal/academic/credentials");
    private static final URI SESSION = URI.create("https://identity.example.test/api/auth/session");
    private static final URI PROFILE = URI.create("https://api.tpu.ru/v2/auth/user?access_token=test-access&apiKey=test-app");
    private final JsonMapper json = new JsonMapper();
    private final AcademicJsonTransport transport = mock(AcademicJsonTransport.class);
    private final TpuAcademicClient client = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
            "test-app", "test-signing", CONTRACT, json, transport, new ClientRateLimit(100));
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @Test
    void selectsStudentFromVerifiedProfileAndProjectsOnlyExplicitFields() {
        authenticate("student-owner");
        var grades = URI.create("https://api.tpu.ru/v2/client/student/attestation/journals"
                + "?access_token=test-access&apiKey=test-app&semester=2&student_id=71");
        when(transport.request(grades, "GET", Map.of())).thenReturn(json.readTree("""
                {"data":[{"name":"Физика","points":72,"limit":100,"anotherStudent":"private"}]}
                """));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"student-owner\",\"applicationId\":\"registered-app\"}"));

        var answer = client.read(request, "grades", "registered-app");
        assertThat(answer.source()).isEqualTo("tpu");
        assertThat(answer.items()).isEqualTo(json.readTree("""
                [{"subject":"Физика","score":72,"maxScore":100}]
                """));
        verify(transport).request(eq(IDENTITY), eq("POST"), org.mockito.ArgumentMatchers.<Map<String, String>>argThat(
                headers -> headers.get("X-MyTPU-Application").equals("registered-app")
                        && headers.get("Authorization").equals("Bearer " + "b".repeat(43))));
    }

    @Test
    void rejectsAnotherOwnerAndStopsIfSessionIsRevokedBeforeReply() {
        authenticate("different-owner");
        assertThatThrownBy(() -> client.read(request, "grades", "registered-app"))
                .isInstanceOf(AcademicSession.Failure.class).hasMessage("academic_access_denied");
        verify(transport).request(eq(IDENTITY), eq("POST"), any());
        verify(transport).request(PROFILE, "GET", Map.of());
        verifyNoMoreInteractions(transport);

        authenticate("student-owner");
        var absence = URI.create("https://api.tpu.ru/v2/client/student/attestation/absence"
                + "?access_token=test-access&apiKey=test-app&semester=2&student_id=71");
        when(transport.request(absence, "GET", Map.of())).thenReturn(json.readTree("{\"data\":[]}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenThrow(
                new AcademicSession.Failure(org.springframework.http.HttpStatus.UNAUTHORIZED, "session_required"));
        assertThatThrownBy(() -> client.read(request, "attendance", "registered-app"))
                .hasMessage("session_required");
    }

    @Test
    void signsSortedScheduleFieldsAndNormalizesTimes() {
        assertThat(TpuAcademicClient.signature(Map.of("z", "2", "a", "1"), "secret"))
                .isEqualTo("2d8e6150e2e24d68e7a9041885d6d716");
        var contract = new TpuAcademicContract(CONTRACT, json);
        assertThat(contract.items("schedule", json.readTree("""
                {"data":[{"begin":"2026-12-10 08:30:00","finish":"2026-12-10 10:05:00","name":"Математика","room":"310"}]}
                """))).isEqualTo(json.readTree("""
                [{"dayOfWeek":"THURSDAY","start":"08:30","end":"10:05","subject":"Математика","room":"310"}]
                """));
    }

    private void authenticate(String owner) {
        request.removeHeader("X-MyTPU-Session");
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        when(transport.request(eq(IDENTITY), eq("POST"), any())).thenReturn(json.readTree(
                "{\"ownerId\":\"" + owner + "\",\"accessToken\":\"test-access\"}"));
        when(transport.request(PROFILE, "GET", Map.of())).thenReturn(json.readTree(
                "{\"owner\":\"student-owner\",\"student\":71,\"semester\":2,\"group\":\"DEMO\"}"));
    }
}
