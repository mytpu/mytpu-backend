package org.mytpu.gateway.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mytpu.gateway.admin.AdminAuditLog;
import org.mytpu.gateway.admin.CatalogAdminController;
import org.mytpu.gateway.admin.CatalogAdminController.FieldView;
import org.mytpu.gateway.catalog.IntegrationCatalog;
import org.mytpu.gateway.catalog.IntegrationStatus;
import org.mytpu.gateway.runtime.DescribedFields;
import org.mytpu.gateway.runtime.GatewayControl;
import org.mytpu.gateway.runtime.Messages;
import org.mytpu.gateway.runtime.ToolLimits;
import org.mytpu.gateway.runtime.ToolRegistry;
import org.mytpu.tool.api.HealthStatus;
import org.mytpu.tool.api.Integration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

/** В «Интеграциях» у «Своих учебных данных» видны отдельные поля grades и absences. */
class AcademicCatalogTest {

    @Test
    void academicIntegrationExposesGradesAndAbsencesSeparately() {
        @SuppressWarnings("unchecked")
        ObjectProvider<TpuAcademicClient> client = mock(ObjectProvider.class);
        var integration = new AcademicMockIntegration(mock(Messages.class), new MockEnvironment(), client,
                JsonMapper.builder().build(), "");
        IntegrationCatalog catalog = mock(IntegrationCatalog.class);
        when(catalog.all()).thenReturn(List.of(integration));
        when(catalog.status()).thenReturn(List.of(new IntegrationStatus("academic", "Свои учебные данные", List.of(),
                true, HealthStatus.up(), List.of(), List.of())));
        ToolRegistry registry = mock(ToolRegistry.class);
        when(registry.all()).thenReturn(List.of());
        GatewayControl control = mock(GatewayControl.class);
        ToolLimits limits = mock(ToolLimits.class);
        when(limits.overrides()).thenReturn(Map.of());
        CatalogAdminController controller = new CatalogAdminController(catalog, registry, control, limits,
                mock(Messages.class), mock(JdbcClient.class), mock(PlatformTransactionManager.class),
                mock(AdminAuditLog.class), new DescribedFields());

        var view = controller.catalog().getFirst();

        assertThat(view.outputFields()).extracting(FieldView::name).containsExactly("grades", "absences");
        assertThat(view.outputFields()).extracting(FieldView::sensitivity).containsExactly("personal", "personal");
    }
}
