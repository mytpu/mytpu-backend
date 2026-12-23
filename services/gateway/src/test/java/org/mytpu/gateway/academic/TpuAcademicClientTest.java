package org.mytpu.gateway.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
    private static final String LIVE_CONTRACT = """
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
    private static final String LIST_CONTRACT = LIVE_CONTRACT
            .replace("\"ownerId\":\"/user_id\"", "\"ownerId\":\"/user_id\",\"scheduleRequest\":\"/group\",\"studentId\":\"/student\",\"semester\":\"/semester\"")
            .replace("\"path\":\"/rasp/event\"", "\"path\":\"/client/rasp/event/list\"")
            .replace("\"items\":\"/event\"", "\"items\":\"/data\"");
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
        when(transport.request(eq(grades), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":[{"name":"Физика","points":72,"limit":100,"position":"Экзамен","anotherStudent":"private"}]}
                """));

        var answer = client.read(request, "grades", "registered-app");
        assertThat(answer.source()).isEqualTo("tpu");
        assertThat(answer.items()).isEqualTo(json.readTree("""
                [{"subject":"Физика","score":72,"maxScore":100,"kind":"Экзамен"}]
                """));
        verify(transport).request(eq(IDENTITY), eq("POST"), org.mockito.ArgumentMatchers.<Map<String, String>>argThat(
                headers -> headers.get("X-MyTPU-Application").equals("registered-app")
                        && headers.get("Authorization").equals("Bearer " + "b".repeat(43))),
                any(Duration.class));
    }

    @Test
    void rejectsAnotherOwnerAndPropagatesResourceSessionError() {
        authenticate("different-owner");
        assertThatThrownBy(() -> client.read(request, "grades", "registered-app"))
                .isInstanceOf(AcademicSession.Failure.class).hasMessage("academic_access_denied");
        verify(transport).request(eq(IDENTITY), eq("POST"), any(), any(Duration.class));
        verify(transport).request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class));
        verifyNoMoreInteractions(transport);

        authenticate("student-owner");
        var absence = URI.create("https://api.tpu.ru/v2/client/student/attestation/absence"
                + "?access_token=test-access&apiKey=test-app&semester=2&student_id=71");
        when(transport.request(eq(absence), eq("GET"), eq(Map.of()), any(Duration.class))).thenThrow(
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
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", LIVE_CONTRACT, json, transport, new ClientRateLimit(100));

        request.removeHeader("X-MyTPU-Session");
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"user_id\":505601,\"lichnost_id\":505601}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"505601\",\"applicationId\":\"registered-app\"}"));

        var studyInfo = URI.create("https://api.tpu.ru/v2/student/info-study?access_token=test-access&apiKey=test-app");
        when(transport.request(eq(studyInfo), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":{"studies":[{"id":203904,"study":{"current":{"semester":3}}}]}}
                """));

        var journals = URI.create("https://api.tpu.ru/v2/client/student/attestation/journals"
                + "?access_token=test-access&apiKey=test-app&semester=3&student_id=203904");
        when(transport.request(eq(journals), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":[
                  {"subject":{"name":"Физика","position":"Экзамен"},"checkpoints":[{"summary":{"score":11.4,"limit":13}},{"summary":{"score":8.2,"limit":10}}]},
                  {"subject":{"name":"Числовая позиция","position":8},"checkpoints":[{"summary":{"score":10,"limit":20}}]},
                  {"subject":{"name":"Без КТ"},"checkpoints":[]}
                ]}
                """));
        var grades = liveClient.read(request, "grades", "registered-app");
        assertThat(grades.items()).isEqualTo(json.readTree("""
                [{"subject":"Физика","score":20,"maxScore":23,"kind":"Экзамен"},
                 {"subject":"Числовая позиция","score":10,"maxScore":20},
                 {"subject":"Без КТ"}]
                """));

        var absence = URI.create("https://api.tpu.ru/v2/client/student/attestation/absence"
                + "?access_token=test-access&apiKey=test-app&semester=3&student_id=203904");
        when(transport.request(eq(absence), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":[{"name":"Физика","absence":2,"absence_all":5}]}
                """));
        assertThat(liveClient.read(request, "attendance", "registered-app").items()).isEqualTo(json.readTree("[]"));
        assertThat(liveClient.read(request, "absences", "registered-app").items()).isEqualTo(json.readTree("""
                [{"subject":"Физика","absence":2,"absenceAll":5}]
                """));

        var rasp = URI.create("https://api.tpu.ru/v2/rasp/event?access_token=test-access&apiKey=test-app");
        when(transport.request(eq(rasp), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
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
    void selectsRequestedScheduleWeekAndSignsDateRange() {
        authenticate("student-owner");
        request.addParameter("date", "2026-12-16");
        request.setQueryString("date=2026-12-16");
        var from = "2026-12-14 00:00:00";
        var to = "2026-12-20 23:59:59";
        var sig = TpuAcademicClient.signature(
                Map.of("date_start", from, "date_end", to, "request", "DEMO"), "test-signing");
        var rasp = URI.create("https://api.tpu.ru/v2/client/rasp/event/list"
                + "?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00"
                + "&request=DEMO&sig=" + sig);
        when(transport.request(eq(rasp), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("{\"data\":[]}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"student-owner\",\"applicationId\":\"registered-app\"}"));

        var answer = client.read(request, "schedule", "registered-app");
        assertThat(answer.items()).isEqualTo(json.readTree("[]"));
        verify(transport).request(eq(rasp), eq("GET"), eq(Map.of()), any(Duration.class));
    }

    @Test
    void sendsRequestedWeekToRaspEventWithoutRequestAndSignature() {
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", LIVE_CONTRACT, json, transport, new ClientRateLimit(100));
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        request.addParameter("date", "2026-12-16");
        request.setQueryString("date=2026-12-16");
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"user_id\":505601,\"lichnost_id\":505601}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"505601\",\"applicationId\":\"registered-app\"}"));
        var rasp = URI.create("https://api.tpu.ru/v2/rasp/event?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00");
        when(transport.request(eq(rasp), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("{\"event\":[]}"));

        assertThat(liveClient.read(request, "schedule", "registered-app").items()).isEqualTo(json.readTree("[]"));
        verify(transport).request(eq(rasp), eq("GET"), eq(Map.of()), any(Duration.class));
    }

    @Test
    void rejectsForeignWeekFromRaspEventWhenFallbackIsUnavailable() {
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", LIVE_CONTRACT, json, transport, new ClientRateLimit(100));
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        request.addParameter("date", "2026-12-16");
        request.setQueryString("date=2026-12-16");
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"user_id\":505601,\"lichnost_id\":505601}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"505601\",\"applicationId\":\"registered-app\"}"));
        var studyInfo = URI.create("https://api.tpu.ru/v2/student/info-study?access_token=test-access&apiKey=test-app");
        when(transport.request(eq(studyInfo), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"data\":{\"studies\":[]}}"));
        var rasp = URI.create("https://api.tpu.ru/v2/rasp/event?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00");
        when(transport.request(eq(rasp), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"event":[{"start":"2026-12-08 10:25:00","end":"2026-12-08 12:00:00",
                  "disciplina":[{"full_name":"Старая неделя"}]}]}
                """));

        assertThatThrownBy(() -> liveClient.read(request, "schedule", "registered-app"))
                .isInstanceOf(AcademicSession.Failure.class)
                .hasMessage("academic_unavailable");
    }

    @Test
    void fillsGradeAndAbsenceKindsFromStudyPlanAndCachesIt() {
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", LIVE_CONTRACT, json, transport, new ClientRateLimit(100));
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"user_id\":505601,\"lichnost_id\":505601}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"505601\",\"applicationId\":\"registered-app\"}"));
        var studyInfo = URI.create("https://api.tpu.ru/v2/student/info-study"
                + "?access_token=test-access&apiKey=test-app");
        when(transport.request(eq(studyInfo), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":{"studies":[{"id":203904,"study":{"current":{"semester":3}},
                  "gruppa":{"plan_id":32865}}]}}
                """));
        var plan = URI.create("https://up.tpu.ru/up-viewer/ru/rs/up/UPContentBySemestr/32865");
        when(transport.request(plan, "GET", Map.of(), Duration.ofSeconds(8))).thenReturn(json.readTree("""
                {"plan":{"rows":[
                  {"name":"Семестр 3","index":"","attestZach":"3","attestEkz":"","attestKP":"","attestKR":""},
                  {"name":"Физика","index":"Б1.1","attestZach":"3","attestEkz":"","attestKP":"","attestKR":""},
                  {"name":"Математика","index":"Б1.2","attestZach":"3*","attestEkz":"","attestKP":"","attestKR":""},
                  {"name":"Химия","index":"Б1.3","attestZach":"","attestEkz":"3","attestKP":"","attestKR":""}
                ]}}
                """));
        var journals = URI.create("https://api.tpu.ru/v2/client/student/attestation/journals"
                + "?access_token=test-access&apiKey=test-app&semester=3&student_id=203904");
        when(transport.request(eq(journals), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":[
                  {"subject":{"name":"Физика","semester":3},"checkpoints":[{"summary":{"score":80,"limit":100}}]},
                  {"subject":{"name":"Математика","semester":3},"checkpoints":[{"summary":{"score":70,"limit":100}}]},
                  {"subject":{"name":"Химия","semester":3},"checkpoints":[{"summary":{"score":90,"limit":100}}]},
                  {"subject":{"name":"Без плана","semester":3},"checkpoints":[{"summary":{"score":60,"limit":100}}]},
                  {"subject":{"name":"Физика","semester":1},"checkpoints":[{"summary":{"score":60,"limit":100}}]}
                ]}
                """));
        var absence = URI.create("https://api.tpu.ru/v2/client/student/attestation/absence"
                + "?access_token=test-access&apiKey=test-app&semester=3&student_id=203904");
        when(transport.request(eq(absence), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":[{"name":"Физика","absence":2,"absence_all":5},
                         {"name":"Без плана","absence":1,"absence_all":4}]}
                """));

        assertThat(liveClient.read(request, "grades", "registered-app").items()).isEqualTo(json.readTree("""
                [{"subject":"Физика","score":80,"maxScore":100,"kind":"Зачёт"},
                 {"subject":"Математика","score":70,"maxScore":100,"kind":"Дифференцированный зачёт"},
                 {"subject":"Химия","score":90,"maxScore":100,"kind":"Экзамен"},
                 {"subject":"Без плана","score":60,"maxScore":100},
                 {"subject":"Физика","score":60,"maxScore":100}]
                """));
        assertThat(liveClient.read(request, "absences", "registered-app").items()).isEqualTo(json.readTree("""
                [{"subject":"Физика","absence":2,"absenceAll":5,"kind":"Зачёт"},
                 {"subject":"Без плана","absence":1,"absenceAll":4}]
                """));
        verify(transport, org.mockito.Mockito.times(1))
                .request(plan, "GET", Map.of(), Duration.ofSeconds(8));
    }

    @Test
    void doesNotRetryTheStudyPlanOnEveryGradesRequestAfterAFailure() {
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", LIVE_CONTRACT, json, transport, new ClientRateLimit(100));
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"user_id\":505601,\"lichnost_id\":505601}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"505601\",\"applicationId\":\"registered-app\"}"));
        var studyInfo = URI.create("https://api.tpu.ru/v2/student/info-study"
                + "?access_token=test-access&apiKey=test-app");
        when(transport.request(eq(studyInfo), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":{"studies":[{"id":203904,"study":{"current":{"semester":3}},
                  "gruppa":{"plan_id":32865}}]}}
                """));
        var plan = URI.create("https://up.tpu.ru/up-viewer/ru/rs/up/UPContentBySemestr/32865");
        when(transport.request(eq(plan), eq("GET"), any(), any())).thenThrow(AcademicJsonTransport.unavailable());
        var journals = URI.create("https://api.tpu.ru/v2/client/student/attestation/journals"
                + "?access_token=test-access&apiKey=test-app&semester=3&student_id=203904");
        when(transport.request(eq(journals), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":[{"subject":{"name":"Физика","semester":3},"checkpoints":[{"summary":{"score":80,"limit":100}}]}]}
                """));

        assertThat(liveClient.read(request, "grades", "registered-app").items()).isEqualTo(json.readTree("""
                [{"subject":"Физика","score":80,"maxScore":100}]
                """));
        assertThat(liveClient.read(request, "grades", "registered-app").items()).isEqualTo(json.readTree("""
                [{"subject":"Физика","score":80,"maxScore":100}]
                """));
        verify(transport, org.mockito.Mockito.times(1)).request(eq(plan), eq("GET"), any(), any());
    }

    @Test
    void rejectsUnsafePathsInContract() {
        String unsafe = CONTRACT.replace("\"profile\":{", "\"profile\":{\"studyInfoPath\":\"https://evil.test/x\",");
        assertThatThrownBy(() -> new TpuAcademicContract(unsafe, json))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void servesTheSameGroupScheduleFromCacheForTheWholeAudience() {
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", LIST_CONTRACT, json, transport, new ClientRateLimit(100));
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        request.addParameter("date", "2026-12-16");
        request.setQueryString("date=2026-12-16");
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"user_id\":505601,\"group\":\"G-1\"}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"505601\",\"applicationId\":\"registered-app\"}"));
        var from = "2026-12-14 00:00:00";
        var to = "2026-12-20 23:59:59";
        var sig = TpuAcademicClient.signature(
                Map.of("date_start", from, "date_end", to, "request", "G-1"), "test-signing");
        var rasp = URI.create("https://api.tpu.ru/v2/client/rasp/event/list"
                + "?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00"
                + "&request=G-1&sig=" + sig);
        when(transport.request(eq(rasp), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("{\"data\":[]}"));

        assertThat(liveClient.read(request, "schedule", "registered-app").items()).isEqualTo(json.readTree("[]"));
        assertThat(liveClient.read(request, "schedule", "registered-app").items()).isEqualTo(json.readTree("[]"));

        verify(transport, org.mockito.Mockito.times(1)).request(eq(rasp), eq("GET"), eq(Map.of()), any(Duration.class));
    }

    @Test
    void audienceBurstWaitsForASlotInsteadOfFailingImmediately() throws Exception {
        var queueTransport = mock(AcademicJsonTransport.class);
        var limited = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", CONTRACT, json, queueTransport, new ClientRateLimit(100),
                1, 150, 100);
        MockHttpServletRequest first = new MockHttpServletRequest();
        first.addHeader("X-MyTPU-Session", "b".repeat(43));
        MockHttpServletRequest second = new MockHttpServletRequest();
        second.addHeader("X-MyTPU-Session", "b".repeat(43));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(queueTransport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenAnswer(call -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return json.readTree("{\"ownerId\":\"student-owner\",\"accessToken\":\"test-access\"}");
        });
        when(queueTransport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"owner\":\"student-owner\",\"student\":71,\"semester\":2,\"group\":\"DEMO\"}"));
        when(queueTransport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"student-owner\",\"applicationId\":\"registered-app\"}"));
        var journals = URI.create("https://api.tpu.ru/v2/client/student/attestation/journals"
                + "?access_token=test-access&apiKey=test-app&semester=2&student_id=71");
        when(queueTransport.request(eq(journals), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("{\"data\":[]}"));

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var inFlight = executor.submit(() -> limited.read(first, "grades", "registered-app"));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            try {
                assertThatThrownBy(() -> limited.read(second, "grades", "registered-app"))
                        .isInstanceOf(AcademicSession.Failure.class).hasMessage("rate_limited");
            } finally {
                release.countDown();
            }
            assertThat(inFlight.get(5, TimeUnit.SECONDS).source()).isEqualTo("tpu");
        }
    }

    @Test
    void switchesToListPathWhenDatesIgnoredByRaspEvent() {
        String contract = LIVE_CONTRACT.replace("\"ownerId\":\"/user_id\"",
                "\"ownerId\":\"/user_id\",\"scheduleRequest\":\"/group\",\"studentId\":\"/student\",\"semester\":\"/semester\"");
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", contract, json, transport, new ClientRateLimit(100));
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        request.addParameter("date", "2026-12-16");
        request.setQueryString("date=2026-12-16");
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"user_id\":505601,\"group\":\"G-1\"}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"505601\",\"applicationId\":\"registered-app\"}"));
        var raspEvent = URI.create("https://api.tpu.ru/v2/rasp/event?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00");
        when(transport.request(eq(raspEvent), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"event":[{"start":"2026-12-08 10:25:00","end":"2026-12-08 12:00:00",
                  "disciplina":[{"full_name":"Старая неделя"}]}]}
                """));
        var from = "2026-12-14 00:00:00";
        var to = "2026-12-20 23:59:59";
        var sig = TpuAcademicClient.signature(
                Map.of("date_start", from, "date_end", to, "request", "G-1"), "test-signing");
        var raspList = URI.create("https://api.tpu.ru/v2/client/rasp/event/list"
                + "?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00"
                + "&request=G-1&sig=" + sig);
        when(transport.request(eq(raspList), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":[{"start":"2026-12-15 10:25:00","end":"2026-12-15 12:00:00",
                  "disciplina":[{"full_name":"Новая неделя"}]}]}
                """));

        assertThat(liveClient.read(request, "schedule", "registered-app").items()).isEqualTo(json.readTree("""
                [{"dayOfWeek":"TUESDAY","start":"10:25","end":"12:00","subject":"Новая неделя",
                  "room":"","building":"","teacher":"","kind":""}]
                """));
        verify(transport).request(eq(raspEvent), eq("GET"), eq(Map.of()), any(Duration.class));
        verify(transport).request(eq(raspList), eq("GET"), eq(Map.of()), any(Duration.class));
    }

    @Test
    void takesStudentGroupTitleFromStudyInfoForFallbackSchedule() {
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", LIVE_CONTRACT, json, transport, new ClientRateLimit(100));
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        request.addParameter("date", "2026-12-16");
        request.setQueryString("date=2026-12-16");
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"user_id\":505601}"));
        var studyInfo = URI.create("https://api.tpu.ru/v2/student/info-study?access_token=test-access&apiKey=test-app");
        when(transport.request(eq(studyInfo), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":{"studies":[{"id":203904,"gruppa":{"id":44645,"title":"8К53Т","plan_id":32865},
                  "study":{"current":{"semester":3}}}]}}
                """));
        var raspEvent = URI.create("https://api.tpu.ru/v2/rasp/event?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00");
        when(transport.request(eq(raspEvent), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"event":[{"start":"2026-12-08 10:25:00","end":"2026-12-08 12:00:00",
                  "disciplina":[{"full_name":"Старая неделя"}],"gruppa":[{"title":"8И52"},{"title":"8К53Т"}]}]}
                """));
        var from = "2026-12-14 00:00:00";
        var to = "2026-12-20 23:59:59";
        var sig = TpuAcademicClient.signature(
                Map.of("date_start", from, "date_end", to, "request", "8К53Т"), "test-signing");
        var raspList = URI.create("https://api.tpu.ru/v2/client/rasp/event/list"
                + "?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00"
                + "&request=8%D0%9A53%D0%A2&sig=" + sig);
        when(transport.request(eq(raspList), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":[{"start":"2026-12-15 10:25:00","end":"2026-12-15 12:00:00",
                  "disciplina":[{"full_name":"Новая неделя"}]}]}
                """));

        assertThat(liveClient.read(request, "schedule", "registered-app").items()).isEqualTo(json.readTree("""
                [{"dayOfWeek":"TUESDAY","start":"10:25","end":"12:00","subject":"Новая неделя",
                  "room":"","building":"","teacher":"","kind":""}]
                """));
        verify(transport).request(eq(raspList), eq("GET"), eq(Map.of()), any(Duration.class));
    }

    @Test
    void fallsBackToListWhenRaspEventReturnsEmptyForRequestedWeek() {
        String contract = LIVE_CONTRACT.replace("\"ownerId\":\"/user_id\"",
                "\"ownerId\":\"/user_id\",\"scheduleRequest\":\"/group\",\"studentId\":\"/student\",\"semester\":\"/semester\"");
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", contract, json, transport, new ClientRateLimit(100));
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        request.addParameter("date", "2026-12-16");
        request.setQueryString("date=2026-12-16");
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"user_id\":505601,\"group\":\"G-1\"}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"505601\",\"applicationId\":\"registered-app\"}"));
        var raspEvent = URI.create("https://api.tpu.ru/v2/rasp/event?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00");
        when(transport.request(eq(raspEvent), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("{\"event\":[]}"));
        var from = "2026-12-14 00:00:00";
        var to = "2026-12-20 23:59:59";
        var sig = TpuAcademicClient.signature(
                Map.of("date_start", from, "date_end", to, "request", "G-1"), "test-signing");
        var raspList = URI.create("https://api.tpu.ru/v2/client/rasp/event/list"
                + "?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00"
                + "&request=G-1&sig=" + sig);
        when(transport.request(eq(raspList), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":[{"start":"2026-12-16 08:30:00","end":"2026-12-16 10:05:00",
                  "disciplina":[{"full_name":"Из списка"}]}]}
                """));

        assertThat(liveClient.read(request, "schedule", "registered-app").items()).isEqualTo(json.readTree("""
                [{"dayOfWeek":"WEDNESDAY","start":"08:30","end":"10:05","subject":"Из списка",
                  "room":"","building":"","teacher":"","kind":""}]
                """));
    }

    @Test
    void keepsRaspEventWhenItReturnsTheRequestedWeek() {
        String contract = LIVE_CONTRACT.replace("\"ownerId\":\"/user_id\"",
                "\"ownerId\":\"/user_id\",\"scheduleRequest\":\"/group\",\"studentId\":\"/student\",\"semester\":\"/semester\"");
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", contract, json, transport, new ClientRateLimit(100));
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        request.addParameter("date", "2026-12-16");
        request.setQueryString("date=2026-12-16");
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"user_id\":505601,\"group\":\"G-1\"}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"505601\",\"applicationId\":\"registered-app\"}"));
        var raspEvent = URI.create("https://api.tpu.ru/v2/rasp/event?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00");
        when(transport.request(eq(raspEvent), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"event":[{"start":"2026-12-15 10:25:00","end":"2026-12-15 12:00:00",
                  "disciplina":[{"full_name":"Эта неделя"}]}]}
                """));
        var from = "2026-12-14 00:00:00";
        var to = "2026-12-20 23:59:59";
        var sig = TpuAcademicClient.signature(
                Map.of("date_start", from, "date_end", to, "request", "G-1"), "test-signing");
        var raspList = URI.create("https://api.tpu.ru/v2/client/rasp/event/list"
                + "?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00"
                + "&request=G-1&sig=" + sig);

        assertThat(liveClient.read(request, "schedule", "registered-app").items()).isEqualTo(json.readTree("""
                [{"dayOfWeek":"TUESDAY","start":"10:25","end":"12:00","subject":"Эта неделя",
                  "room":"","building":"","teacher":"","kind":""}]
                """));
        verify(transport, never()).request(eq(raspList), eq("GET"), eq(Map.of()), any(Duration.class));
    }

    @Test
    void teacherWithoutStudentIdsGetsEmptyGradesButRealSchedule() {
        String contract = LIVE_CONTRACT.replace("\"ownerId\":\"/user_id\",",
                "\"ownerId\":\"/user_id\",\"scheduleRequest\":\"/group\",\"studentId\":\"/student\",\"semester\":\"/semester\",");
        var liveClient = new TpuAcademicClient("https://identity.example.test", "a".repeat(43),
                "test-app", "test-signing", contract, json, transport, new ClientRateLimit(100));
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"505601\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"user_id\":505601,\"group\":\"PREP-1\"}"));
        when(transport.request(eq(SESSION), eq("GET"), any())).thenReturn(json.readTree(
                "{\"id\":\"505601\",\"applicationId\":\"registered-app\"}"));
        var studyInfo = URI.create("https://api.tpu.ru/v2/student/info-study"
                + "?access_token=test-access&apiKey=test-app");
        when(transport.request(eq(studyInfo), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("{\"data\":[]}"));
        var raspEvent = URI.create("https://api.tpu.ru/v2/rasp/event?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00");
        when(transport.request(eq(raspEvent), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("{\"event\":[]}"));
        var from = "2026-12-14 00:00:00";
        var to = "2026-12-20 23:59:59";
        var sig = TpuAcademicClient.signature(
                Map.of("date_start", from, "date_end", to, "request", "PREP-1"), "test-signing");
        var raspList = URI.create("https://api.tpu.ru/v2/client/rasp/event/list"
                + "?access_token=test-access&apiKey=test-app"
                + "&date_end=2026-12-20+23%3A59%3A59&date_start=2026-12-14+00%3A00%3A00"
                + "&request=PREP-1&sig=" + sig);
        when(transport.request(eq(raspList), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree("""
                {"data":[{"start":"2026-12-14 16:10:00","end":"2026-12-14 17:45:00",
                  "disciplina":[{"full_name":"Практика"}],"lichnost":[{"title":"Иванов И.И."}],"tip":{"full_name":"Практика"}}]}
                """));

        assertThat(liveClient.read(request, "grades", "registered-app").items()).isEqualTo(json.readTree("[]"));
        request.addParameter("date", "2026-12-16");
        request.setQueryString("date=2026-12-16");
        assertThat(liveClient.read(request, "schedule", "registered-app").items()).isEqualTo(json.readTree("""
                [{"dayOfWeek":"MONDAY","start":"16:10","end":"17:45","subject":"Практика",
                  "room":"","building":"","teacher":"Иванов И.И.","kind":"Практика"}]
                """));
    }


    private void authenticate(String owner) {
        request.removeHeader("X-MyTPU-Session");
        request.addHeader("X-MyTPU-Session", "b".repeat(43));
        when(transport.request(eq(IDENTITY), eq("POST"), any(), any(Duration.class))).thenReturn(json.readTree(
                "{\"ownerId\":\"" + owner + "\",\"accessToken\":\"test-access\"}"));
        when(transport.request(eq(PROFILE), eq("GET"), eq(Map.of()), any(Duration.class))).thenReturn(json.readTree(
                "{\"owner\":\"student-owner\",\"student\":71,\"semester\":2,\"group\":\"DEMO\"}"));
    }
}
