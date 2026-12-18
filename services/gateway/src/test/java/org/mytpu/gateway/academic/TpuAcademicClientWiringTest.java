package org.mytpu.gateway.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.mytpu.gateway.runtime.ClientRateLimit;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

/**
 * Конструктор с @Value и несколькими перегрузками должен собираться Spring так же, как живой профиль стенда:
 * иначе релиз с academic-live не стартует, а CI проверяет только academic-mock. Новые лимиты — необязательные свойства.
 */
class TpuAcademicClientWiringTest {
    private static final String CONTRACT = """
            {"profile":{"ownerId":"/owner","studentId":"/student","semester":"/semester","scheduleRequest":"/group"},
             "grades":{"items":"/data","fields":{"subject":"/name","score":"/points","maxScore":"/limit"}},
             "attendance":{"mode":"empty"},
             "schedule":{"items":"/data","fields":{"start":"/begin","end":"/finish","subject":"/name","room":"/room"}}}
            """.replace("\n", " ");

    @Test
    void startsWithExistingStandPropertiesAndDefaultsForTheNewLimits() {
        context().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(TpuAcademicClient.class);
        });
    }

    @Test
    void acceptsExplicitLimitsThroughProperties() {
        context()
                .withPropertyValues("mytpu.gateway.academic.max-concurrent=24",
                        "mytpu.gateway.academic.queue-wait-ms=12000",
                        "mytpu.gateway.academic.app-calls-per-minute=2500",
                        "mytpu.gateway.academic.plan-timeout-ms=9000")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(TpuAcademicClient.class);
                });
    }

    private ApplicationContextRunner context() {
        return new ApplicationContextRunner()
                .withUserConfiguration(Config.class)
                .withPropertyValues(
                        "spring.profiles.active=academic-live",
                        "GATEWAY_IDENTITY_URL=https://identity.example.test",
                        "academic_identity_key=" + "a".repeat(43),
                        "tpu_academic_api_key=test-app",
                        "tpu_academic_signing_key=test-signing",
                        "tpu_academic_contract=" + CONTRACT);
    }

    @Configuration
    @Import(TpuAcademicClient.class)
    static class Config {
        @Bean
        JsonMapper jsonMapper() {
            return new JsonMapper();
        }

        @Bean
        ClientRateLimit limits() {
            return new ClientRateLimit(100);
        }

        @Bean
        AcademicJsonTransport transport() {
            return mock(AcademicJsonTransport.class);
        }
    }
}
