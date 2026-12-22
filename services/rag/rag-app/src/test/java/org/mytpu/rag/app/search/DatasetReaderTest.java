package org.mytpu.rag.app.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mytpu.rag.search.ingest.DatasetReader;
import org.mytpu.rag.search.ingest.SourceDocument;

class DatasetReaderTest {
    @TempDir
    Path dir;

    @Test
    void stripsDuplicatedSidebarMenuFromTpuPagesOnly() throws IOException {
        Files.writeString(dir.resolve("help-tpu.json"), """
                {"collectedAt":"2026-12-01T00:00:00Z","articles":[]}
                """);
        String menu = "Университет\\nПодразделения\\nПротиводействие коррупции\\n";
        Files.writeString(dir.resolve("tpu-site.jsonl"),
                "{\"url\":\"https://tpu.ru/university/leadership\",\"title\":\"Ректорат\",\"headings\":[\"Ректорат\"],"
                        + "\"fetchedAt\":\"2026-12-01T00:00:00Z\",\"text\":\"" + menu + menu + "Ректорат\\nАдрес: пр. Ленина, 30\"}\n"
                        + "{\"url\":\"https://devdocs.tpu.ru/books/test\",\"title\":\"Книга\",\"headings\":[],"
                        + "\"fetchedAt\":\"2026-12-01T00:00:00Z\",\"text\":\"" + menu + menu + "Основной текст\"}\n");

        List<SourceDocument> docs = new DatasetReader().read(dir);

        assertThat(docs).hasSize(2);
        SourceDocument tpuDoc = docs.get(0);
        assertThat(tpuDoc.getSections()).singleElement().satisfies(section -> {
            assertThat(section.getText()).doesNotContain("Противодействие коррупции");
            assertThat(section.getText()).contains("Адрес: пр. Ленина, 30");
        });
        SourceDocument devdocs = docs.get(1);
        assertThat(devdocs.getSections()).singleElement().satisfies(section ->
                assertThat(section.getText()).contains("Противодействие коррупции"));
    }
}
