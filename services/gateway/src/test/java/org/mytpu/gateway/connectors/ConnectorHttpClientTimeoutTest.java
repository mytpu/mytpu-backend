package org.mytpu.gateway.connectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class ConnectorHttpClientTimeoutTest {
    @Test
    void boundsTimeoutToTheConfiguredMaximum() {
        assertThat(ConnectorHttpClient.boundedTimeout(null)).isEqualTo(ConnectorHttpClient.MAX_TIMEOUT);
        assertThat(ConnectorHttpClient.boundedTimeout(Duration.ofSeconds(30)))
                .isEqualTo(ConnectorHttpClient.MAX_TIMEOUT);
        assertThat(ConnectorHttpClient.boundedTimeout(Duration.ofMillis(250)))
                .isEqualTo(Duration.ofMillis(250));
    }

    @Test
    void rejectsZeroAndNegativeTimeout() {
        assertThatThrownBy(() -> ConnectorHttpClient.boundedTimeout(Duration.ZERO))
                .isInstanceOfSatisfying(ConnectorHttpClient.CallFailed.class,
                        failure -> assertThat(failure.code()).isEqualTo("timeout"));
        assertThatThrownBy(() -> ConnectorHttpClient.boundedTimeout(Duration.ofMillis(-1)))
                .isInstanceOfSatisfying(ConnectorHttpClient.CallFailed.class,
                        failure -> assertThat(failure.code()).isEqualTo("timeout"));
    }
}
