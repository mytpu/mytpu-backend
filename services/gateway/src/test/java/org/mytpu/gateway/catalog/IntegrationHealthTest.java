package org.mytpu.gateway.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mytpu.tool.api.ErrorCode;
import org.mytpu.tool.api.HealthStatus;
import org.mytpu.tool.api.ToolResult;

class IntegrationHealthTest {
    private final IntegrationHealth health = new IntegrationHealth();

    @Test
    void marksDegradedAndDownAfterASeriesOfUpstreamFailures() {
        assertThat(health.combine("academic", HealthStatus.up()).status()).isEqualTo(HealthStatus.State.UP);
        for (int i = 0; i < 2; i++) fail();
        assertThat(health.combine("academic", HealthStatus.up()).status()).isEqualTo(HealthStatus.State.UP);
        fail();
        assertThat(health.combine("academic", HealthStatus.up()).status()).isEqualTo(HealthStatus.State.DEGRADED);
        fail();
        fail();
        assertThat(health.combine("academic", HealthStatus.up()).status()).isEqualTo(HealthStatus.State.DOWN);
    }

    @Test
    void successResetsTheFailureSeries() {
        fail();
        fail();
        fail();
        health.record("academic", ToolResult.ok(new org.mytpu.tool.api.ToolAnswer<>("ok", Map.of(), null)));
        assertThat(health.combine("academic", HealthStatus.up()).status()).isEqualTo(HealthStatus.State.UP);
    }

    @Test
    void ignoresNonUpstreamErrors() {
        for (int i = 0; i < 5; i++) {
            health.record("academic", ToolResult.failed(ErrorCode.INVALID_ARGUMENTS, "bad"));
        }
        assertThat(health.combine("academic", HealthStatus.up()).status()).isEqualTo(HealthStatus.State.UP);
    }

    private void fail() {
        health.record("academic", ToolResult.failed(ErrorCode.UPSTREAM_TIMEOUT, "timeout"));
    }
}
