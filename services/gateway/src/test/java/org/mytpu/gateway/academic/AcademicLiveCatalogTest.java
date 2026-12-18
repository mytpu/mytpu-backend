package org.mytpu.gateway.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mytpu.gateway.runtime.DescribedFields;
import org.mytpu.gateway.runtime.Messages;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

/** В academic-live интеграция отдаёт два новых инструмента, а не общие поля grades/absences. */
class AcademicLiveCatalogTest {

    @Test
    void liveIntegrationRegistersBothToolsWithClassifiedFields() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("academic-live");
        Messages messages = mock(Messages.class);
        when(messages.text(anyString())).thenReturn("текст");
        @SuppressWarnings("unchecked")
        ObjectProvider<TpuAcademicClient> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(mock(TpuAcademicClient.class));

        var integration = new AcademicMockIntegration(messages, environment, provider,
                JsonMapper.builder().build(), "app");

        assertThat(integration.tools()).extracting(tool -> tool.descriptor().name())
                .containsExactly("academic_grades", "academic_absences");
        assertThat(integration.fields()).isEmpty();
        var described = new DescribedFields();
        assertThat(described.allOf(integration.tools().get(0).descriptor()))
                .extracting(DescribedFields.Field::name).containsExactly("grades");
        assertThat(described.allOf(integration.tools().get(1).descriptor()))
                .extracting(DescribedFields.Field::name).containsExactly("absences");
        for (var tool : integration.tools()) {
            assertThat(tool.descriptor().scope()).isEqualTo("academic.read");
            assertThat(tool.descriptor().sensitivity()).isEqualTo(org.mytpu.tool.api.Sensitivity.PERSONAL);
        }
    }
}
