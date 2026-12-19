package org.mytpu.rag.app.search;

import static org.assertj.core.api.Assertions.assertThat;

import kotlin.jvm.functions.Function1;
import org.junit.jupiter.api.Test;
import org.mytpu.rag.search.RagProperties;
import org.mytpu.rag.search.ingest.Chunker;
import org.mytpu.rag.search.ingest.SectionText;

class ChunkerTest {
    @Test
    void splitsASingleOversizedTokenBeforeEmbedding() {
        Function1<String, Integer> characters = String::length;
        var chunker = new Chunker(new RagProperties.Chunk(10, 20), characters);
        String text = "a".repeat(100);

        var chunks = chunker.chunk("Документ", new SectionText("Документ", text));

        assertThat(chunks).hasSize(10);
        assertThat(chunks).allSatisfy(chunk -> {
            assertThat(chunk.getTokens()).isLessThanOrEqualTo(10);
            assertThat(chunk.getText().length()).isLessThanOrEqualTo(10);
            assertThat(chunk.getText()).matches("a{10}");
        });
    }
}
