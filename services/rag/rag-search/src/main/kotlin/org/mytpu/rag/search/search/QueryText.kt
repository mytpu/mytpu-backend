package org.mytpu.rag.search.search

/** Подготовка запроса: нижний регистр, ё → е, длина до 200 символов; для полнотекста — слова через OR (документ 19). */
object QueryText {
    private const val MAX_LENGTH = 200
    private val WORD = Regex("[\\p{L}\\p{N}]{2,}")

    /** Минимальная длина слова для нечёткой ветки (pg_trgm): 3-буквенное слово слишком легко даёт случайное сходство. */
    const val MIN_FUZZY_WORD = 3

    fun normalize(query: String): String =
        query.trim().lowercase().replace('ё', 'е').take(MAX_LENGTH)

    /**
     * `to_tsquery` из слов запроса через `|`: короткое слово (2 буквы) идёт префиксом (`сп:*`), более длинные — как есть.
     * Слова — только буквы и цифры, поэтому синтаксис tsquery не сломать.
     */
    fun orTsQuery(text: String): String? =
        WORD.findAll(text).map { it.value }.distinct()
            .joinToString(" | ") { if (it.length == 2) "$it:*" else it }
            .ifBlank { null }

    /** Слова запроса для нечёткого сравнения с текстом куска (pg_trgm): длина ≥ [MIN_FUZZY_WORD]. */
    fun fuzzyWords(text: String): List<String> =
        WORD.findAll(text).map { it.value }.filter { it.length >= MIN_FUZZY_WORD }.distinct().toList()
}
