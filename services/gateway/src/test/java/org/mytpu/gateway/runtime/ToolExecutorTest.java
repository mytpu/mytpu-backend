package org.mytpu.gateway.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mytpu.gateway.catalog.IntegrationHealth;
import org.mytpu.gateway.runtime.personal.PersonalDisclosure;
import org.mytpu.tool.api.CallContext;
import org.mytpu.tool.api.Channel;
import org.mytpu.tool.api.Integration;
import org.mytpu.tool.api.Tool;
import org.mytpu.tool.api.ToolAnswer;
import org.mytpu.tool.api.ToolDescriptor;
import org.mytpu.tool.api.ToolResult;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.json.JsonMapper;

/** Запрос (и сессия в нём) доходит до инструмента, который исполняется в отдельном виртуальном потоке. */
class ToolExecutorTest {

    @AfterEach
    void cleanup() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void propagatesRequestAttributesIntoTheToolThread() {
        AtomicReference<RequestAttributes> seen = new AtomicReference<>();
        Tool<ProbeInput, ProbeOutput> tool = new Tool<>() {
            private final ToolDescriptor descriptor = ToolDescriptor.read("probe", "probe.read")
                    .input(ProbeInput.class).output(ProbeOutput.class).build();

            @Override
            public ToolDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public ToolResult<ProbeOutput> call(CallContext context, ProbeInput input) {
                seen.set(RequestContextHolder.getRequestAttributes());
                return ToolResult.ok(new ToolAnswer<>("ok", new ProbeOutput("x"), null));
            }
        };
        ToolExecutor executor = executor(tool);
        ServletRequestAttributes attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);

        ToolResult<?> result = executor.execute(call("probe"));

        assertThat(result).isInstanceOf(ToolResult.Ok.class);
        assertThat(seen.get()).isSameAs(attributes);
        assertThat(RequestContextHolder.getRequestAttributes()).isSameAs(attributes);
    }

    @Test
    void withoutRequestTheToolThreadHasNoAttributes() {
        AtomicReference<RequestAttributes> seen = new AtomicReference<>();
        Tool<ProbeInput, ProbeOutput> tool = new Tool<>() {
            private final ToolDescriptor descriptor = ToolDescriptor.read("probe", "probe.read")
                    .input(ProbeInput.class).output(ProbeOutput.class).build();

            @Override
            public ToolDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public ToolResult<ProbeOutput> call(CallContext context, ProbeInput input) {
                seen.set(RequestContextHolder.getRequestAttributes());
                return ToolResult.ok(new ToolAnswer<>("ok", new ProbeOutput("x"), null));
            }
        };
        ToolExecutor executor = executor(tool);

        executor.execute(call("probe"));

        assertThat(seen.get()).isNull();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ToolExecutor executor(Tool tool) {
        ToolRegistry registry = mock(ToolRegistry.class);
        when(registry.find("probe")).thenReturn(Optional.of(new RegisteredTool(mock(Integration.class), tool)));
        ClientRateLimit clientLimit = mock(ClientRateLimit.class);
        when(clientLimit.allow(anyString())).thenReturn(true);
        ToolLimits limits = mock(ToolLimits.class);
        when(limits.timeout(any())).thenReturn(Duration.ofSeconds(1));
        when(limits.cacheTtl(any())).thenReturn(Duration.ZERO);
        ToolCache cache = mock(ToolCache.class);
        when(cache.get(anyString())).thenReturn(Optional.empty());
        AuditLog audit = mock(AuditLog.class);
        PersonalDisclosure disclosure = mock(PersonalDisclosure.class);
        when(disclosure.admit(any(), any())).thenReturn(new PersonalDisclosure.Admission(null, 0));
        when(disclosure.release(any(), any(), any(), any())).thenAnswer(call -> call.getArgument(2));
        when(disclosure.cacheTtl(any(), any())).thenReturn(Duration.ZERO);
        Messages messages = mock(Messages.class);
        ArgsHasher hasher = mock(ArgsHasher.class);
        when(hasher.of(any())).thenReturn("hash");
        ResponseFields fields = mock(ResponseFields.class);
        when(fields.strip(any(), any())).thenAnswer(call -> call.getArgument(0));
        return new ToolExecutor(registry, List.of(), clientLimit, limits, cache, audit, disclosure, messages,
                JsonMapper.builder().build(), hasher, fields, mock(IntegrationHealth.class));
    }

    private static CallRequest call(String name) {
        return new CallRequest(new CallContext("user", Set.of(), "client", Channel.MCP, Set.of("probe.read"), "req-1"),
                CallerPolicy.unrestricted(), name, null);
    }

    public record ProbeInput() {
    }

    public record ProbeOutput(String value) {
    }
}
