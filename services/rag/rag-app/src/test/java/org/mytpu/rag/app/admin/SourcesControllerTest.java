package org.mytpu.rag.app.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** Переиндексация из консоли: без файла — 400 source_no_file, с файлом — задача reindex. */
class SourcesControllerTest {

    @Test
    void reindexWithoutFileIsRejectedWithoutEnqueueing() {
        Fixture fixture = fixture(0L);

        assertThatThrownBy(() -> fixture.controller.reindex(42L, null))
                .isInstanceOf(AdminProblem.class)
                .satisfies(error -> {
                    AdminProblem problem = (AdminProblem) error;
                    assertThat(problem.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(problem.getCode()).isEqualTo("source_no_file");
                });
    }

    @Test
    void reindexWithFileEnqueuesTask() {
        Fixture fixture = fixture(1L);
        when(fixture.jobs.enqueue(42L, "reindex", null)).thenReturn(7L);

        assertThat(fixture.controller.reindex(42L, null))
                .containsEntry("sourceId", 42L)
                .containsEntry("jobId", 7L);
    }

    private record Fixture(SourcesController controller, IngestJobs jobs) {
    }

    private static Fixture fixture(long files) {
        JdbcClient jdbc = mock(JdbcClient.class);
        JdbcClient.StatementSpec existing = mock(JdbcClient.StatementSpec.class);
        JdbcClient.StatementSpec count = mock(JdbcClient.StatementSpec.class);
        JdbcClient.MappedQuerySpec<Long> existingRows = mock(JdbcClient.MappedQuerySpec.class);
        JdbcClient.MappedQuerySpec<Long> countRows = mock(JdbcClient.MappedQuerySpec.class);
        when(jdbc.sql(contains("SELECT count(*) FROM sources"))).thenReturn(existing);
        when(jdbc.sql(contains("SELECT count(*) FROM files"))).thenReturn(count);
        when(existing.param(anyString(), org.mockito.ArgumentMatchers.any())).thenReturn(existing);
        when(count.param(anyString(), org.mockito.ArgumentMatchers.any())).thenReturn(count);
        // Kotlin Long::class.java — примитив long, а не java.lang.Long.
        when(existing.query(long.class)).thenReturn(existingRows);
        when(count.query(long.class)).thenReturn(countRows);
        when(existingRows.single()).thenReturn(1L);
        when(countRows.single()).thenReturn(files);
        IngestJobs jobs = mock(IngestJobs.class);
        SourcesController controller = new SourcesController(jdbc, mock(PlatformTransactionManager.class),
                mock(AdminFiles.class), jobs);
        return new Fixture(controller, jobs);
    }
}
