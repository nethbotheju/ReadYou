package me.ash.reader.infrastructure.android

object TtsTextChunker {
    const val DEFAULT_MAX_CHUNK_LENGTH = 700

    private val sentenceEndings = setOf('.', '!', '?', '。', '！', '？')
    private val closingCharacters = setOf('"', '\'', '”', '’', ')', ']', '»')

    fun chunk(text: String, maxLength: Int = DEFAULT_MAX_CHUNK_LENGTH): List<String> {
        val limit = maxLength.coerceAtLeast(50)
        val normalized = normalize(text)
        if (normalized.isEmpty()) return emptyList()

        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        fun flush() {
            val value = current.toString().trim()
            if (value.isNotEmpty()) chunks += value
            current.clear()
        }

        fun appendPiece(piece: String) {
            val trimmed = piece.trim()
            if (trimmed.isEmpty()) return
            if (current.isNotEmpty() && current.length + 1 + trimmed.length > limit) flush()
            if (trimmed.length > limit) {
                var start = 0
                while (start < trimmed.length) {
                    val end = (start + limit).coerceAtMost(trimmed.length)
                    val split = findBreak(trimmed, start, end)
                    val part = trimmed.substring(start, split).trim()
                    if (part.isNotEmpty()) {
                        if (current.isNotEmpty() && current.length + 1 + part.length > limit) flush()
                        if (current.isNotEmpty()) current.append(' ')
                        current.append(part)
                        if (current.length >= limit || split < trimmed.length) flush()
                    }
                    start = split
                    while (start < trimmed.length && trimmed[start].isWhitespace()) start++
                }
                return
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(trimmed)
        }

        normalized.split(Regex("\\n+")).forEach { paragraph ->
            val trimmed = paragraph.trim()
            if (trimmed.isEmpty()) return@forEach
            val sentences = splitSentences(trimmed)
            if (sentences.isEmpty()) {
                appendPiece(trimmed)
            } else {
                sentences.forEach(::appendPiece)
            }
        }
        flush()
        return chunks
    }

    private fun normalize(text: String): String {
        if (text.isBlank()) return ""
        return text
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace('\u00A0', ' ')
            .replace('\u200B', ' ')
            .replace('\uFEFF', ' ')
            .lineSequence()
            .map { line -> line.replace(Regex("[ \\t]+"), " ").trim() }
            .joinToString("\n")
            .replace(Regex("\\n{2,}"), "\n")
            .trim()
    }

    private fun splitSentences(paragraph: String): List<String> {
        val sentences = mutableListOf<String>()
        val current = StringBuilder()
        var index = 0
        while (index < paragraph.length) {
            val ch = paragraph[index]
            current.append(ch)
            if (ch in sentenceEndings) {
                var next = index + 1
                while (next < paragraph.length && paragraph[next] in closingCharacters) {
                    current.append(paragraph[next])
                    next++
                }
                val boundary =
                    next >= paragraph.length ||
                        paragraph[next].isWhitespace() ||
                        (ch in setOf('。', '！', '？'))
                if (boundary) {
                    val sentence = current.toString().trim()
                    if (sentence.isNotEmpty()) sentences += sentence
                    current.clear()
                }
                index = next - 1
            }
            index++
        }
        val remainder = current.toString().trim()
        if (remainder.isNotEmpty()) sentences += remainder
        return sentences
    }

    private fun findBreak(text: String, start: Int, end: Int): Int {
        if (end >= text.length) return text.length
        val min = start + (end - start) / 2
        for (i in end downTo min) {
            val ch = text[i - 1]
            if (ch.isWhitespace() || ch == ',' || ch == '，' || ch == ';' || ch == '；') {
                return i
            }
        }
        return end
    }
}
