package org.mytpu.rag.app.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.List;

import org.junit.jupiter.api.Test;

/** QueryText — Kotlin object: тест через Java, чтобы не заводить Kotlin-тесты в rag-app. */
class QueryTextTest {

    private static Object call(String name, Object... args) throws Exception {
        Class<?> type = Class.forName("org.mytpu.rag.search.search.QueryText");
        Object instance = type.getField("INSTANCE").get(null);
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == args.length) {
                return method.invoke(instance, args);
            }
        }
        throw new NoSuchMethodException(name);
    }

    @Test
    void normalizesQuery() throws Exception {
        assertThat(call("normalize", "  Ёлка  ")).isEqualTo("елка");
    }

    @Test
    void twoLetterWordsBecomePrefixes() throws Exception {
        assertThat(call("orTsQuery", "справка сп")).isEqualTo("справка | сп:*");
    }

    @Test
    void noWordsGivesNull() throws Exception {
        assertThat(call("orTsQuery", "?!")).isNull();
    }

    @Test
    void fuzzyWordsKeepOnlyLongWords() throws Exception {
        @SuppressWarnings("unchecked")
        List<String> words = (List<String>) call("fuzzyWords", "справка сп стипендя справка");
        assertThat(words).containsExactly("справка", "стипендя");
    }
}
