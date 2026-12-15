package org.mytpu.gateway.academic;

import java.io.IOException;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("academic-mock")
class AcademicMockData {
    static final List<String> RESOURCES = List.of("schedule", "attendance", "grades", "absences");

    private final JsonNode fixtures;

    AcademicMockData(JsonMapper json) throws IOException {
        try (var input = new ClassPathResource("academic/mock-students.json").getInputStream()) {
            fixtures = AcademicFixtureSchema.validate(json.readTree(input));
        }
    }

    JsonNode items(String owner, String resource) {
        return fixtures.path(owner).path(resource);
    }

    record Answer(String source, JsonNode items) { }
}
