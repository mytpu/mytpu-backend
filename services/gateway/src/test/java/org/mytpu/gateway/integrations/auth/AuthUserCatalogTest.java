package org.mytpu.gateway.integrations.auth;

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
import org.mytpu.gateway.admin.CatalogAdminController.ToolView;
import org.mytpu.gateway.catalog.IntegrationCatalog;
import org.mytpu.gateway.catalog.IntegrationStatus;
import org.mytpu.gateway.runtime.DescribedFields;
import org.mytpu.gateway.runtime.GatewayControl;
import org.mytpu.gateway.runtime.Messages;
import org.mytpu.gateway.runtime.RegisteredTool;
import org.mytpu.gateway.runtime.ToolLimits;
import org.mytpu.gateway.runtime.ToolRegistry;
import org.mytpu.tool.api.HealthStatus;
import org.mytpu.tool.api.Integration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** Каталог показывает все поля ответа auth_user, но мастер ключей по-прежнему выключает только личные. */
class AuthUserCatalogTest {

    @Test
    void outputFieldsContainAllFourFieldsWhileToggleableFieldsKeepOnlyTwo() {
        AuthUserTool tool = new AuthUserTool(null, null);
        var descriptor = tool.descriptor();
        Integration integration = mock(Integration.class);
        when(integration.id()).thenReturn("auth");
        ToolRegistry registry = mock(ToolRegistry.class);
        when(registry.all()).thenReturn(List.of(new RegisteredTool(integration, tool)));
        IntegrationCatalog catalog = mock(IntegrationCatalog.class);
        when(catalog.status()).thenReturn(List.of(new IntegrationStatus("auth", "API авторизации ТПУ", List.of(), true,
                HealthStatus.up(), List.of(), List.of("auth_user"))));
        GatewayControl control = mock(GatewayControl.class);
        when(control.toolEnabled("auth_user")).thenReturn(true);
        ToolLimits limits = mock(ToolLimits.class);
        when(limits.overrides()).thenReturn(Map.of());
        when(limits.cacheTtl(descriptor)).thenReturn(Duration.ZERO);
        when(limits.timeout(descriptor)).thenReturn(Duration.ofSeconds(10));
        when(limits.ratePerMinute(descriptor)).thenReturn(30);
        CatalogAdminController controller = new CatalogAdminController(catalog, registry, control, limits,
                mock(Messages.class), mock(JdbcClient.class), mock(PlatformTransactionManager.class),
                mock(AdminAuditLog.class), new DescribedFields());

        ToolView view = controller.catalog().getFirst().tools().getFirst();

        assertThat(view.fields()).extracting(FieldView::name).containsExactly("fullName", "email");
        assertThat(view.outputFields()).extracting(FieldView::name)
                .containsExactly("userId", "lichnostId", "fullName", "email");
        assertThat(view.outputFields()).extracting(FieldView::sensitivity)
                .containsExactly("public", "public", "personal", "sensitive");
    }
}
