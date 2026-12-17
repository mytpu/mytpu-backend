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
              "grades":{"items":"/data","fields":{"subject":"/name","score":"/points","maxScore":"/limit","kind":"/position"}},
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
                {"data":[{"name":"Физика","points":72,"limit":100,"position":"Экзамен","anotherStudent":"private"}]}
                """));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"student-owner\",\"applicationId\":\"registered-app\"}"));

        var answer = client.read(request, "grades", "registered-app");
        assertThat(answer.source()).isEqualTo("tpu");
        assertThat(answer.items()).isEqualTo(json.readTree("""
                [{"subject":"Физика","score":72,"maxScore":100,"kind":"Экзамен"}]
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
        assertThat(contract.items("absences", json.readTree("{\"data\":[]}"))).isEqualTo(json.readTree("[]"));
        assertThat(contract.items("schedule", json.readTree("""
                {"data":[{"begin":"2026-12-10 08:30:00","finish":"2026-12-10 10:05:00","name":"Математика","room":"310"}]}
                """))).isEqualTo(json.readTree("""
                [{"dayOfWeek":"THURSDAY","start":"08:30","end":"10:05","subject":"Математика","room":"310",
                  "building":"","teacher":"","kind":""}]
                """));
    }

    @Test
    void readsLiveTpuStudyInfoCheckpointsRaspEventAndEmptyAttendance() {
        String liveContract = """
                {
                  "profile":{"ownerId":"/user_id","studyInfoPath":"/student/info-study","studentId":"/data/studies/0/id","semester":"/data/studies/0/study/current/semester"},
                  "grades":{"mode":"tpu_checkpoints","items":"/data","fields":{"subject":"/subject/name"},"checkpoints":"/checkpoints","checkpointScore":"/summary/score","checkpointLimit":"/summary/limit"},
                  "attendance":{"mode":"empty"},
                  "absences":{"items":"/data","fields":{"subject":"/name","absence":"/absence","absenceAll":"/absence_all"}},
                  "schedule":{"path":"/rasp/event","optionalRoom":true,"items":"/event","fields":{
                    "start":"/start","end":"/end","subject":"/disciplina/0/full_name","room":"/place/nomer",
                    "building":"/place/korpus","teacher":"/lichnost/*/title","kind":"/tip/full_name"}}
                }
                """;
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", liveContract, json, transport, new ClientRateLimit(100));

        request.removeHeader("X-MyTPU-Session");
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        when(transport.request(eq(IDENTITY), eq("POST"), any())).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(PROFILE, "GET", Map.of())).thenReturn(json.readTree(
                "{\"user_id\":505601,\"lichnost_id\":505601}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"505601\",\"applicationId\":\"registered-app\"}"));

        var studyInfo = URI.create("https://api.tpu.ru/v2/student/info-study?access_token=test-access&apiKey=test-app");
        when(transport.request(studyInfo, "GET", Map.of())).thenReturn(json.readTree("""
                {"data":{"studies":[{"id":203904,"study":{"current":{"semester":3}}}]}}
                """));

        var journals = URI.create("https://api.tpu.ru/v2/client/student/attestation/journals"
                + "?access_token=test-access&apiKey=test-app&semester=3&student_id=203904");
        when(transport.request(journals, "GET", Map.of())).thenReturn(json.readTree("""
                {"data":[
                  {"subject":{"name":"Физика","position":"Экзамен"},"checkpoints":[{"summary":{"score":11.4,"limit":13}},{"summary":{"score":8.2,"limit":10}}]},
                  {"subject":{"name":"Числовая позиция","position":8},"checkpoints":[{"summary":{"score":10,"limit":20}}]},
                  {"subject":{"name":"Без КТ"},"checkpoints":[]}
                ]}
                """));
        var grades = liveClient.read(request, "grades", "registered-app");
        assertThat(grades.items()).isEqualTo(json.readTree("""
                [{"subject":"Физика","score":20,"maxScore":23,"kind":"Экзамен"},
                 {"subject":"Числовая позиция","score":10,"maxScore":20}]
                """));

        var absence = URI.create("https://api.tpu.ru/v2/client/student/attestation/absence"
                + "?access_token=test-access&apiKey=test-app&semester=3&student_id=203904");
        when(transport.request(absence, "GET", Map.of())).thenReturn(json.readTree("""
                {"data":[{"name":"Физика","absence":2,"absence_all":5}]}
                """));
        assertThat(liveClient.read(request, "attendance", "registered-app").items()).isEqualTo(json.readTree("[]"));
        assertThat(liveClient.read(request, "absences", "registered-app").items()).isEqualTo(json.readTree("""
                [{"subject":"Физика","absence":2,"absenceAll":5}]
                """));

        var rasp = URI.create("https://api.tpu.ru/v2/rasp/event?access_token=test-access&apiKey=test-app");
        when(transport.request(rasp, "GET", Map.of())).thenReturn(json.readTree("""
                {"event":[
                  {"start":"2026-12-08 16:10:00","end":"2026-12-08 17:45:00","place":null,
                   "disciplina":[{"full_name":"Онлайн-лекция"}],"tip":{"full_name":"Практика"}},
                  {"start":"2026-12-07 08:30:00","end":"2026-12-07 10:05:00","place":{"korpus":10,"nomer":"201/3"},
                   "disciplina":[{"full_name":"Математика"}],"lichnost":[{"title":" Преподаватель А "},{"title":"Преподаватель Б"}],
                   "tip":{"full_name":"Лекция"}},
                  {"start":"2026-12-09 10:25:00","end":"2026-12-09 12:00:00",
                   "disciplina":[{"full_name":"Инженерная графика"}]}
                ]}
                """));
        assertThat(liveClient.read(request, "schedule", "registered-app").items()).isEqualTo(json.readTree("""
                [
                  {"dayOfWeek":"MONDAY","start":"08:30","end":"10:05","subject":"Математика","room":"201/3",
                   "building":"10","teacher":"Преподаватель А, Преподаватель Б","kind":"Лекция"},
                  {"dayOfWeek":"TUESDAY","start":"16:10","end":"17:45","subject":"Онлайн-лекция","room":"",
                   "building":"","teacher":"","kind":"Практика"},
                  {"dayOfWeek":"WEDNESDAY","start":"10:25","end":"12:00","subject":"Инженерная графика",
                   "room":"","building":"","teacher":"","kind":""}
                ]
                """));
    }

    @Test
    void rejectsUnsafePathsInContract() {
        String unsafe = CONTRACT.replace("\"profile\":{", "\"profile\":{\"studyInfoPath\":\"https://evil.test/x\",");
        assertThatThrownBy(() -> new TpuAcademicContract(unsafe, json))
                .isInstanceOf(IllegalStateException.class);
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
