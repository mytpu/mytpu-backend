package org.mytpu.rag.app.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

/**
 * Проверки SQL-части нечёткого поиска без БД: разбор строки SEARCH_SQL (Kotlin companion) —
 * trgm-ветка, фильтр доступа, параметры; pg_trgm-выражений и GUC не дублируем.
 */
class HybridDocsSearchTest {

    private static String searchSql() throws Exception {
        // private const val в Kotlin companion: доступно статическим accessor'ом access$getSEARCH_SQL$cp()
        Class<?> type = Class.forName("org.mytpu.rag.search.search.HybridDocsSearch");
        Method accessor = type.getDeclaredMethod("access$getSEARCH_SQL$cp");
        accessor.setAccessible(true);
        return (String) accessor.invoke(null);
    }

    @Test
    void fuzzyBranchAndAccessFilterPresent() throws Exception {
        String sql = searchSql();
        assertThat(sql).isNotNull();
        assertThat(sql).contains("word_similarity(w, lower(c.text))");
        assertThat(sql).contains("w <% lower(c.text)");
        assertThat(sql).doesNotContain("similarity(lower(c.text), w)");
        assertThat(sql).contains("unnest(:words::text[])");
        assertThat(sql).contains(":fuzzyPool");
        assertThat(sql).contains(":hasWords");

        // фильтр доступа должен быть и в нечёткой ветке: до её LIMIT, а не только в финальном SELECT
        int fuzzyStart = sql.indexOf("fuzzy AS (");
        int fuzzyFilter = sql.indexOf("d.status = 'active' AND d.access = ANY(:access)", fuzzyStart);
        int fuzzyLimit = sql.indexOf("LIMIT :fuzzyPool", fuzzyStart);
        assertThat(fuzzyFilter).isGreaterThan(fuzzyStart).isLessThan(fuzzyLimit);
    }

    @Test
    void textBranchesDoNotForceFoundAndAreDeduplicated() throws Exception {
        String sql = searchSql();
        assertThat(sql).doesNotContain("strong_txt");
        assertThat(sql).doesNotContain("AS strong");
        assertThat(sql).doesNotContain(":fuzzyFoundThreshold");
        // один chunk_id, попавший и в txt, и в fuzzy, получает RRF один раз
        int allStart = sql.indexOf("txt_all AS (");
        int fusedStart = sql.indexOf("fused AS (");
        assertThat(sql.substring(allStart, fusedStart)).contains("GROUP BY chunk_id");
        assertThat(sql.substring(allStart, fusedStart)).contains("UNION ALL");
    }

    @Test
    void returnsMatchedChunkTextAndLexicalCandidates() throws Exception {
        String sql = searchSql();
        // модель получает текст найденного куска, а не начало всего раздела
        assertThat(sql).contains("c.text AS chunk_text");
        assertThat(sql).doesNotContain("s.text AS section_text");
        assertThat(sql).contains("plainto_tsquery('russian', :rawQuery)");
        assertThat(sql).contains("SELECT chunk_id, r FROM lex");
        // лексическая ветка не включает found сама по себе — иначе 8 из 9 безответных давали ложный ответ
        assertThat(sql).doesNotContain("in_lex");
    }

    @Test
    void parametersHaveDefaults() throws Exception {
        Object search = Class.forName("org.mytpu.rag.search.RagProperties$Search")
                .getDeclaredConstructor().newInstance();
        Method fuzzyEnabled = search.getClass().getMethod("getFuzzyEnabled");
        Method threshold = search.getClass().getMethod("getFuzzyThreshold");
        assertThat(fuzzyEnabled.invoke(search)).isEqualTo(true);
        assertThat(threshold.invoke(search)).isEqualTo(0.45);
        assertThat(search.getClass().getMethod("getFuzzyPool").invoke(search)).isEqualTo(60);
    }
}
