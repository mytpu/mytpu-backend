package org.mytpu.assistant.eval.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mytpu.assistant.errors.ChatErrorHandler;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

class AssistantAdminKeyFilterTest {
    private ChatErrorHandler errors;

    @BeforeEach
    void setUp() {
        errors = mock(ChatErrorHandler.class);
        when(errors.body("admin_unauthorized"))
                .thenReturn(Map.of("error", "admin_unauthorized", "message", "нужен ключ"));
    }

    @Test
    void allowsAdminApiOnlyWithAdminKey() throws Exception {
        AssistantAdminKeyFilter filter = filter("fixture");

        var noKey = new MockHttpServletRequest("GET", "/admin/eval/questions");
        assertThat(status(filter, noKey)).isEqualTo(401);

        var wrongKey = new MockHttpServletRequest("POST", "/admin/eval/questions/import");
        wrongKey.addHeader("X-Internal-Key", "other");
        assertThat(status(filter, wrongKey)).isEqualTo(401);

        var valid = new MockHttpServletRequest("GET", "/admin/eval/questions");
        valid.addHeader("X-Internal-Key", "fixture");
        assertThat(status(filter, valid)).isEqualTo(200);
        assertThat(chain(valid).getRequest()).isNotNull();
    }

    @Test
    void emptyConfiguredKeyDeniesEveryone() throws Exception {
        AssistantAdminKeyFilter filter = filter("  ");

        var blank = new MockHttpServletRequest("GET", "/admin/eval/questions");
        blank.addHeader("X-Internal-Key", "");
        assertThat(status(filter, blank)).isEqualTo(401);

        var any = new MockHttpServletRequest("GET", "/admin/eval/questions");
        any.addHeader("X-Internal-Key", "fixture");
        assertThat(status(filter, any)).isEqualTo(401);
    }

    @Test
    void doesNotTouchChatRoutes() throws Exception {
        AssistantAdminKeyFilter filter = filter("fixture");

        var chat = new MockHttpServletRequest("POST", "/api/ai/chat");
        assertThat(status(filter, chat)).isEqualTo(200);
        assertThat(chain(chat).getRequest()).isNotNull();
    }

    private static AssistantAdminKeyFilter filter(String key) {
        return new AssistantAdminKeyFilter(key, errorsInstance(), JsonMapper.builder().build());
    }

    private static ChatErrorHandler errorsInstance() {
        ChatErrorHandler errors = mock(ChatErrorHandler.class);
        when(errors.body("admin_unauthorized"))
                .thenReturn(Map.of("error", "admin_unauthorized", "message", "нужен ключ"));
        return errors;
    }

    private static int status(AssistantAdminKeyFilter filter, MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    private static MockFilterChain chain(MockHttpServletRequest request) throws Exception {
        MockFilterChain chain = new MockFilterChain();
        new AssistantAdminKeyFilter("fixture", errorsInstance(), JsonMapper.builder().build())
                .doFilter(request, new MockHttpServletResponse(), chain);
        return chain;
    }
}
