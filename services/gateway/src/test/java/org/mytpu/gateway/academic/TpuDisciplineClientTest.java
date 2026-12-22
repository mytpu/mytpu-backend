package org.mytpu.gateway.academic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mytpu.gateway.runtime.ClientRateLimit;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class TpuDisciplineClientTest {
    private static final String CONTRACT = """
            {
              "profile": {
                "studyInfoPath": "/student/info-study",
                "ownerId": "/user_id",
                "studentId": "/data/studies/0/id",
                "semester": "/data/studies/0/study/current/semester"
              },
              "schedule": {
                "path": "/rasp/event",
                "items": "/event",
                "fields": {"start": "/start", "end": "/end", "subject": "/disciplina/0/full_name", "room": "/place/nomer"}
              },
              "grades": {
                "items": "/data",
                "fields": {"subject": "/subject/name", "score": "/score", "maxScore": "/max"}
              },
              "attendance": {"mode": "empty"},
              "absences": {"mode": "empty"}
            }
            """;

    private static final String DISCIPLINES_RESPONSE = """
            {
              "status_code": "200", "is_ok": true, "code": 200,
              "data": {
                "iup_id": 10001,
                "discipline": [
                  {
                    "discipline_id": 162,
                    "name": "Операционные системы",
                    "total_hours": 108,
                    "classroom_hours": 56,
                    "credits": 3,
                    "score": null,
                    "grade_title": null,
                    "litera_title": null,
                    "assessment_date": null,
                    "assessment_type": "Экзамен",
                    "assessment_type_id": 1
                  },
                  {
                    "discipline_id": 10516,
                    "name": "Программирование мобильных приложений",
                    "total_hours": 108,
                    "classroom_hours": 56,
                    "credits": 3,
                    "score": 84,
                    "grade_title": "Хорошо",
                    "litera_title": "B",
                    "assessment_date": "20.12.2026",
                    "assessment_type": "Дифференцированный зачет",
                    "assessment_type_id": 3
                  }
                ]
              }
            }
            """;

    private static final String DETAIL_RESPONSE = """
            {
              "code": 200,
              "data": {
                "continuous_assessment": {"score": 21, "max_score": 60, "min_score": 33},
                "midterm_assessment": {"score": 0, "max_score": 40, "min_score": 22},
                "final_assessment": {"max_score": 100, "min_score": 55, "score": 21},
                "missed_contact_hours": 0,
                "graded_activities": [
                  {
                    "type": "Лекционное занятие", "number": 1, "name": "КТ1", "required": false,
                    "due_date": "31.10.2026", "min_score": 0, "max_score": 8, "score": 6.5,
                    "assessment_date": "16.11.2026"
                  },
                  {
                    "type": "Лабораторная работа", "number": 2, "name": "КТ2", "required": false,
                    "due_date": "30.12.2026", "min_score": 0, "max_score": 26, "score": null,
                    "assessment_date": null
                  }
                ]
              }
            }
            """;

    @Test
    void mapsDisciplinesAndDecimalDetailFromLiveShapes() {
        JsonMapper json = JsonMapper.builder().build();
        var list = TpuDisciplineMapper.disciplines(json.readTree(DISCIPLINES_RESPONSE));
        assertEquals(2, list.size());
        assertEquals(162, list.get(0).path("disciplineId").asInt());
        assertEquals(1, list.get(0).path("assessmentTypeId").asInt());
        assertEquals("Экзамен", list.get(0).path("kind").asText());
        assertEquals("Дифференцированный зачёт", list.get(1).path("kind").asText());
        assertFalse(list.get(0).has("score"));
        assertEquals(84.0, list.get(1).path("score").asDouble());
        assertEquals("Хорошо", list.get(1).path("gradeTitle").asText());

        var detail = TpuDisciplineMapper.detail(json.readTree(DETAIL_RESPONSE));
        assertEquals(21.0, detail.path("continuousAssessment").path("score").asDouble());
        assertEquals(60.0, detail.path("continuousAssessment").path("maxScore").asDouble());
        assertEquals(0, detail.path("missedContactHours").asInt());
        assertEquals(2, detail.path("gradedActivities").size());
        assertEquals(6.5, detail.path("gradedActivities").get(0).path("score").asDouble());
        assertFalse(detail.path("gradedActivities").get(1).has("score"));
    }

    @Test
    void clientReadsDisciplinesWithGroupIdAndCachesDetail() {
        JsonMapper json = JsonMapper.builder().build();
        List<URI> called = new ArrayList<>();
        AcademicJsonTransport transport = new AcademicJsonTransport(json) {
            @Override
            JsonNode request(URI uri, String method, Map<String, String> headers, Duration timeout) {
                called.add(uri);
                String path = uri.getPath();
                if ("/internal/academic/credentials".equals(path)) {
                    return json.readTree("{\"ownerId\":\"101\",\"accessToken\":\"tok\"}");
                }
                if ("/v2/auth/user".equals(path)) {
                    return json.readTree("{\"user_id\":101}");
                }
                if ("/v2/student/info-study".equals(path)) {
                    return json.readTree("""
                            {"data":{"studies":[{"id":203904,"gruppa":{"id":44645,"plan_id":32865},"study":{"current":{"semester":3}}}]}}
                            """);
                }
                if ("/v2/client/deaneries/grades/get-disciplines".equals(path)) {
                    return json.readTree(DISCIPLINES_RESPONSE);
                }
                if ("/v2/client/deaneries/grades/get-discipline-detail".equals(path)) {
                    return json.readTree(DETAIL_RESPONSE);
                }
                throw new AssertionError("Unexpected URI: " + uri);
            }
        };

        var client = new TpuAcademicClient(
                "https://identity.internal", "A".repeat(43), "pub-key", "sign-key",
                CONTRACT, json, transport, new ClientRateLimit(100));

        var listReq = new MockHttpServletRequest("GET", "/app/academic/disciplines");
        listReq.addHeader("X-MyTPU-Session", "S".repeat(43));
        var list = client.read(listReq, "disciplines", "cli_app");
        assertEquals("tpu", list.source());
        assertEquals(2, list.items().size());
        assertEquals(21.0, list.items().get(0).path("detail").path("finalAssessment").path("score").asDouble());
        assertEquals(6.5, list.items().get(0).path("detail").path("gradedActivities").get(0).path("score").asDouble());
        assertEquals(0, list.items().get(0).path("detail").path("missedContactHours").asInt());
        assertEquals("Дифференцированный зачёт", list.items().get(1).path("kind").asText());

        URI disciplinesUri = called.stream()
                .filter(u -> u.getPath().endsWith("/get-disciplines")).findFirst().orElseThrow();
        String query = disciplinesUri.getQuery();
        assertTrue(query.contains("student_id=203904"));
        assertTrue(query.contains("semestr=3"));
        assertTrue(query.contains("group_id=44645"));
        assertTrue(query.contains("apiKey=pub-key"));
        assertTrue(query.contains("access_token=tok"));

        // Повторный вызов disciplines и одиночный /discipline должны брать детали из кэша 60 с
        long detailCallsAfterFirst = called.stream()
                .filter(u -> u.getPath().endsWith("/get-discipline-detail")).count();
        assertEquals(2, detailCallsAfterFirst);

        var detailReq = new MockHttpServletRequest("GET", "/app/academic/discipline");
        detailReq.addHeader("X-MyTPU-Session", "S".repeat(43));
        detailReq.setParameter("disciplineId", "162");
        detailReq.setParameter("assessmentTypeId", "1");
        var first = client.readDiscipline(detailReq, "cli_app");
        var second = client.readDiscipline(detailReq, "cli_app");
        assertEquals(first.item(), second.item());
        long detailCallsAfterCache = called.stream()
                .filter(u -> u.getPath().endsWith("/get-discipline-detail")).count();
        assertEquals(2, detailCallsAfterCache);

        var badReq = new MockHttpServletRequest("GET", "/app/academic/discipline");
        badReq.addHeader("X-MyTPU-Session", "S".repeat(43));
        badReq.setParameter("disciplineId", "0");
        badReq.setParameter("assessmentTypeId", "1");
        var failure = assertThrows(AcademicSession.Failure.class, () -> client.readDiscipline(badReq, "cli_app"));
        assertEquals(400, failure.status.value());
    }
}
