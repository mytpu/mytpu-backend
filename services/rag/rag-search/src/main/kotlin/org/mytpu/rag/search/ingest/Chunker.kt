package org.mytpu.rag.search.ingest

import org.mytpu.rag.search.RagProperties

/**
 * Нарезка раздела на куски ~300 токенов по границам абзацев (документ 19).
 * Абзац длиннее предела режется по предложениям; одно слишком длинное предложение — по словам.
 */
class Chunker(
    private val settings: RagProperties.Chunk,
    private val countTokens: (String) -> Int,
) {

    fun chunk(documentTitle: String, section: SectionText): List<ChunkText> {
        val heading = if (section.path == documentTitle) documentTitle else "$documentTitle › ${section.path}"
        val pieces = section.text.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .flatMap { splitOversized(it) }

        val chunks = mutableListOf<ChunkText>()
        val current = StringBuilder()
        var currentTokens = 0
        for (piece in pieces) {
            val tokens = countTokens(piece)
            if (currentTokens > 0 && currentTokens + tokens > settings.targetTokens) {
                chunks += ChunkText(heading, current.toString(), currentTokens)
                current.clear()
                currentTokens = 0
            }
            if (current.isNotEmpty()) current.append('\n')
            current.append(piece)
            currentTokens += tokens
        }
        if (currentTokens > 0) chunks += ChunkText(heading, current.toString(), currentTokens)
        return chunks
    }

    private fun splitOversized(paragraph: String): List<String> {
        if (countTokens(paragraph) <= settings.maxTokens) return listOf(paragraph)
        val sentences = paragraph.split(SENTENCE_END).filter { it.isNotBlank() }
        return sentences.flatMap { sentence ->
            if (countTokens(sentence) <= settings.maxTokens) listOf(sentence) else splitByWords(sentence)
        }
    }

    private fun splitByWords(text: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        val words = text.split(' ').flatMap { word ->
            if (countTokens(word) > settings.targetTokens) splitLongToken(word) else listOf(word)
        }
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (current.isNotEmpty() && countTokens(candidate) > settings.targetTokens) {
                result += current.toString()
                current.clear()
                current.append(word)
            } else {
                current.clear()
                current.append(candidate)
            }
        }
        if (current.isNotEmpty()) result += current.toString()
        return result
    }

    /** Слово без пробелов длиннее лимита режется по символам, чтобы ONNX не получил слишком длинный вход. */
    private fun splitLongToken(token: String): List<String> {
        if (countTokens(token) <= settings.targetTokens) return listOf(token)
        val result = mutableListOf<String>()
        var start = 0
        while (start < token.length) {
            var low = start + 1
            var high = token.length
            var best = low
            while (low <= high) {
                val mid = (low + high) ushr 1
                if (countTokens(token.substring(start, mid)) <= settings.targetTokens) {
                    best = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            if (best < token.length && best > start + 1 &&
                token[best - 1].isHighSurrogate() && token[best].isLowSurrogate()) {
                best--
            }
            if (best <= start) best = start + 1
            result += token.substring(start, best)
            start = best
        }
        return result
    }

    private companion object {
        val SENTENCE_END = Regex("(?<=[.!?…])\\s+")
    }
}
