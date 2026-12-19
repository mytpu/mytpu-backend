package org.mytpu.assistant.limits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.mytpu.assistant.errors.ChatErrorHandler;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

class ClientKeyFilterTest {
    private static final String ORIGIN = "https://mytpu.example.invalid";
    private static final String IDENTITY = "https://identity:8084";
    private final ChatErrorHandler errors = mock(ChatErrorHandler.class);
    private final JsonMapper json = new JsonMapper();

    @Test
    void requiresAnAuthenticationMethodWhenConfigured() {
        assertThatThrownBy(() -> new ClientKeyFilter(" ", "", "", true, errors, json))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void allowsOnlySameOriginCookiesAndMobileCredentialsOnChatRoutes() throws Exception {
        var filter = new ClientKeyFilter("fixture", ORIGIN, IDENTITY, true, errors, json);
        var web = new MockHttpServletRequest("POST", "/api/ai/chat/stream");
        web.setCookies(new Cookie("__Host-mytpu_session", "a".repeat(43)));
        web.addHeader("Origin", ORIGIN);
        assertThat(passes(filter, web)).isTrue();

        var foreign = new MockHttpServletRequest("POST", "/api/ai/chat");
        foreign.setCookies(web.getCookies());
        foreign.addHeader("Origin", "https://other.example.invalid");
        assertThat(passes(filter, foreign)).isFalse();

        var mobile = new MockHttpServletRequest("POST", "/api/ai/chat");
        mobile.addHeader("Authorization", "Bearer " + "b".repeat(43));
        assertThat(passes(filter, mobile)).isTrue();

        var malformed = new MockHttpServletRequest("POST", "/api/ai/chat");
        malformed.addHeader("Authorization", "Bearer not-a-session");
        assertThat(passes(filter, malformed)).isFalse();

        var otherRoute = new MockHttpServletRequest("POST", "/api/ai/schedule/search");
        otherRoute.addHeader("Authorization", mobile.getHeader("Authorization"));
        assertThat(passes(filter, otherRoute)).isFalse();
    }

    @Test
    void keepsCurrentKeyOnlyModeAndRequiresTlsForSessionMode() throws Exception {
        var filter = new ClientKeyFilter("fixture", "", "", true, errors, json);
        var request = new MockHttpServletRequest("POST", "/api/ai/chat");
        assertThat(passes(filter, request)).isFalse();
        request.addHeader("X-Assistant-Key", "fixture");
        assertThat(passes(filter, request)).isTrue();
        assertThatThrownBy(() -> new ClientKeyFilter("fixture", ORIGIN, "http://identity:8084", true, errors, json))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void leavesAdminApiToAssistantAdminKeyFilter() throws Exception {
        var filter = new ClientKeyFilter("fixture", "", "", true, errors, json);
        var admin = new MockHttpServletRequest("GET", "/admin/eval/questions");
        assertThat(passes(filter, admin)).isTrue();

        // Похожий путь, но не /admin/** — по-прежнему нужен ключ клиента чата
        var other = new MockHttpServletRequest("GET", "/administer");
        assertThat(passes(filter, other)).isFalse();
    }

    private static boolean passes(ClientKeyFilter filter, MockHttpServletRequest request) throws Exception {
        var chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        return chain.getRequest() != null;
    }
}
