package org.mytpu.assistant.limits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.mytpu.assistant.config.ChatProperties;
import org.mytpu.assistant.errors.ChatException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

class ChatLimitsTest {
    private static ChatLimits limits(int maxConcurrent, int queueWaitSeconds) {
        var properties = new ChatProperties(4000, 16384, maxConcurrent, 100, 20, queueWaitSeconds, List.of());
        return new ChatLimits(properties, new ClientAddress(properties));
    }

    @Test
    void countsTheLimitBySignedInUserRatherThanSharedClassroomAddress() {
        var properties = new ChatProperties(4000, 16384, 8, 1, 1, 1, List.of());
        ChatLimits limits = new ChatLimits(properties, new ClientAddress(properties));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.10");

        limits.acquire(request, "student-1").release();
        limits.acquire(request, "student-2").release();
        assertThatThrownBy(() -> limits.acquire(request, "student-1"))
                .isInstanceOf(ChatException.class).hasMessage("rate_limited");
    }

    @Test
    void waitsForASlotAndServesTheNextQuestion() throws Exception {
        ChatLimits limits = limits(1, 2);
        ChatLimits.Permit first = limits.acquire(new MockHttpServletRequest());

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var next = executor.submit(() -> limits.acquire(new MockHttpServletRequest()));
            Thread.sleep(100);
            first.release();
            next.get(2, TimeUnit.SECONDS).release();
        }
    }

    @Test
    void refusesWithBusyWhenTheWholeQueueWaitExpires() {
        ChatLimits limits = limits(1, 1);
        ChatLimits.Permit first = limits.acquire(new MockHttpServletRequest());
        try {
            assertThatThrownBy(() -> limits.acquire(new MockHttpServletRequest()))
                    .isInstanceOf(ChatException.class)
                    .satisfies(failure -> {
                        ChatException refused = (ChatException) failure;
                        assertThat(refused.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                        assertThat(refused.code()).isEqualTo("busy");
                    });
        } finally {
            first.release();
        }
        limits.acquire(new MockHttpServletRequest()).release();
    }
}
