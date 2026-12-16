package org.mytpu.gateway.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mytpu.gateway.runtime.Messages;
import org.mytpu.gateway.stats.JournalQueries;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/** CSV «Журнала действий»: BOM, заголовок, фильтры и обезвреживание ячеек. */
class AuditAdminCsvTest {

    @Test
    void adminCsvWritesHeaderFiltersAndEscapedCells() throws Exception {
        JournalQueries journal = mock(JournalQueries.class);
        doAnswer(invocation -> {
            Consumer<JournalQueries.AdminRow> sink = invocation.getArgument(2);
            sink.accept(new JournalQueries.AdminRow(7, Instant.parse("2026-12-16T10:00:00Z"), "42", "Иван \"И\"",
                    "=key.create", "key", "=1+1", "{\"a\":\"b;c\"}", null));
            return null;
        }).when(journal).eachAdminAction(any(), anyInt(), any());
        AuditAdminController controller = new AuditAdminController(journal, mock(Messages.class));

        ResponseEntity<StreamingResponseBody> response = controller.adminCsv(
                "2026-12-16T09:00:00Z", "2026-12-16T11:00:00Z", "42", "key", "obj");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.getBody().writeTo(out);
        String csv = out.toString(StandardCharsets.UTF_8);

        assertThat(csv).startsWith("\uFEFFid;at;actor_id;actor_owner;action;object_type;object_id;before;after\n");
        assertThat(csv).contains("\"Иван \"\"И\"\"\"");
        assertThat(csv).contains("\"'=key.create\"");
        assertThat(csv).contains("\"'=1+1\"");
        assertThat(csv).contains("\"{\"\"a\"\":\"\"b;c\"\"}\"");
        assertThat(response.getHeaders().getContentDisposition().getFilename()).isEqualTo("admin-audit.csv");

        ArgumentCaptor<JournalQueries.AdminFilter> filter = ArgumentCaptor.forClass(JournalQueries.AdminFilter.class);
        verify(journal).eachAdminAction(filter.capture(), anyInt(), any());
        assertThat(filter.getValue().actorId()).isEqualTo("42");
        assertThat(filter.getValue().objectType()).isEqualTo("key");
        assertThat(filter.getValue().objectId()).isEqualTo("obj");
        assertThat(filter.getValue().beforeId()).isNull();
    }
}
