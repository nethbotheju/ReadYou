package me.ash.reader.domain.tts

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

enum class TtsSegmentKind {
    HEADING,
    SENTENCE,
    SOURCE,
}

data class TtsSegment(
    val text: String,
    val pauseAfterMs: Int,
    val kind: TtsSegmentKind = TtsSegmentKind.SENTENCE,
)

object TtsHtmlSegmenter {
    const val HEADING_PAUSE_MS = 650
    const val SENTENCE_PAUSE_MS = 330
    const val CLAUSE_PAUSE_MS = 240
    const val COMMA_PAUSE_MS = 160
    const val LIST_ITEM_PAUSE_MS = 420
    const val PARAGRAPH_PAUSE_MS = 500
    const val SOURCE_PAUSE_MS = 420
    const val BEFORE_SOURCE_PAUSE_MS = 220

    private const val DIGEST_LINK_PREFIX = "https://readyou.local/article/"
    private const val DIGEST_MARK = "\u0001"
    private const val MAX_CLAUSE_LENGTH = 180

    private val terminalPunctuation = setOf('.', '!', '?', '。', '！', '？')
    private val cjkTerminalPunctuation = setOf('。', '！', '？')
    private val closingCharacters = setOf('"', '\'', '”', '’', ')', ']', '»')
    private val headingTags = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private val skipTags = setOf("script", "style", "noscript", "iframe", "svg", "canvas", "nav")
    private val blockContainerTags =
        setOf("div", "section", "article", "main", "header", "footer", "aside", "body")
    private val abbreviations =
        setOf(
            "mr",
            "mrs",
            "ms",
            "dr",
            "prof",
            "sr",
            "jr",
            "st",
            "vs",
            "etc",
            "e.g",
            "i.e",
            "u.s",
            "u.k",
            "a.m",
            "p.m",
            "no",
            "nos",
            "fig",
            "inc",
            "ltd",
            "co",
            "corp",
            "approx",
            "dept",
            "est",
            "min",
            "max",
            "jan",
            "feb",
            "mar",
            "apr",
            "jun",
            "jul",
            "aug",
            "sep",
            "sept",
            "oct",
            "nov",
            "dec",
        )

    fun segment(html: String): List<TtsSegment> {
        if (html.isBlank()) return emptyList()
        val document = Jsoup.parse(html)
        val body = document.body() ?: return emptyList()
        val segments = mutableListOf<TtsSegment>()
        processContainer(body, segments)
        return segments.filter { it.text.isNotBlank() }
    }

    fun toSpeechText(segments: List<TtsSegment>): String =
        segments.joinToString("\n") { it.text }

    private fun processContainer(container: Element, out: MutableList<TtsSegment>) {
        val inline = StringBuilder()

        fun flushInline() {
            if (inline.isNotBlank()) {
                val text = cleanInline(inline.toString())
                inline.clear()
                if (text.isNotBlank()) addParagraph(text, out)
            }
        }

        for (child in container.childNodes()) {
            when (child) {
                is TextNode -> inline.append(normalizeWhitespace(child.text()))
                is Element -> {
                    val tag = child.tagName().lowercase()
                    when {
                        tag in skipTags -> Unit
                        tag in headingTags -> {
                            flushInline()
                            val text = cleanInline(renderInlineChildren(child))
                            if (text.isNotBlank()) addHeading(text, out)
                        }
                        tag == "p" -> {
                            flushInline()
                            val text = cleanInline(renderInlineChildren(child))
                            if (text.isNotBlank()) addParagraph(text, out)
                        }
                        tag == "ul" || tag == "ol" -> {
                            flushInline()
                            processList(child, out)
                        }
                        tag == "blockquote" -> {
                            flushInline()
                            processContainer(child, out)
                        }
                        tag == "figure" -> {
                            flushInline()
                            val caption = child.selectFirst("figcaption")
                            if (caption != null) {
                                val text = cleanInline(renderInlineChildren(caption))
                                if (text.isNotBlank()) addParagraph(text, out)
                            }
                        }
                        tag == "br" -> inline.append(' ')
                        tag == "hr" -> flushInline()
                        tag == "pre" -> {
                            flushInline()
                        }
                        tag in blockContainerTags -> {
                            val hasBlockChildren =
                                child.children().any { blockElement(it) }
                            if (hasBlockChildren) {
                                flushInline()
                                processContainer(child, out)
                            } else {
                                inline.append(renderInlineNode(child))
                            }
                        }
                        else -> inline.append(renderInlineNode(child))
                    }
                }
                else -> Unit
            }
        }
        flushInline()
    }

    private fun blockElement(element: Element): Boolean {
        val tag = element.tagName().lowercase()
        return tag in headingTags ||
            tag == "p" ||
            tag == "ul" ||
            tag == "ol" ||
            tag == "blockquote" ||
            tag == "figure" ||
            tag == "pre" ||
            tag == "hr" ||
            (tag in blockContainerTags && element.children().any(::blockElement))
    }

    private fun processList(list: Element, out: MutableList<TtsSegment>) {
        for (child in list.children()) {
            when (child.tagName().lowercase()) {
                "li" -> {
                    val nestedLists = child.children().filter { it.tagName().lowercase() == "ul" || it.tagName().lowercase() == "ol" }
                    val inlineNodes = child.childNodes().filterNot { it is Element && (it.tagName().lowercase() == "ul" || it.tagName().lowercase() == "ol") }
                    val text = cleanInline(renderInlineNodes(inlineNodes))
                    if (text.isNotBlank()) addListItem(text, out)
                    nestedLists.forEach { processList(it, out) }
                }
                "ul", "ol" -> processList(child, out)
            }
        }
    }

    private fun addHeading(rawText: String, out: MutableList<TtsSegment>) {
        var text = rawText.trim()
        if (text.isEmpty()) return
        if (text.last() !in terminalPunctuation && text.last() != ':' && text.last() != ';') {
            text += "."
        }
        out += TtsSegment(text, HEADING_PAUSE_MS, TtsSegmentKind.HEADING)
    }

    private fun addParagraph(rawText: String, out: MutableList<TtsSegment>) {
        var text = rawText.trim()
        if (text.isEmpty()) return
        if (text.last() !in terminalPunctuation) text += "."
        addSentenceGroup(text, PARAGRAPH_PAUSE_MS, out)
    }

    private fun addListItem(rawText: String, out: MutableList<TtsSegment>) {
        var text = rawText.trim()
        if (text.isEmpty()) return
        if (text.last() !in terminalPunctuation) text += "."
        addSentenceGroup(text, LIST_ITEM_PAUSE_MS, out)
    }

    private fun addSentenceGroup(
        text: String,
        finalPauseMs: Int,
        out: MutableList<TtsSegment>,
    ) {
        val sentences = splitSentences(text)
        if (sentences.isEmpty()) return
        sentences.forEachIndexed { sentenceIndex, sentence ->
            val startsWithSource = sentence.startsWith("From ", ignoreCase = true)
            val nextStartsWithSource =
                sentences.getOrNull(sentenceIndex + 1)?.startsWith("From ", ignoreCase = true) == true
            val isLast = sentenceIndex == sentences.lastIndex
            val sentencePause =
                when {
                    isLast -> finalPauseMs
                    nextStartsWithSource -> BEFORE_SOURCE_PAUSE_MS
                    startsWithSource -> SOURCE_PAUSE_MS
                    else -> SENTENCE_PAUSE_MS
                }
            val clauses = splitClauses(sentence)
            clauses.forEachIndexed { clauseIndex, clause ->
                val clauseText = clause.trim()
                if (clauseText.isEmpty()) return@forEachIndexed
                val isLastClause = clauseIndex == clauses.lastIndex
                val pause =
                    if (isLastClause) {
                        sentencePause
                    } else {
                        when (clauseText.lastOrNull()) {
                            ':', ';' -> CLAUSE_PAUSE_MS
                            ',' -> COMMA_PAUSE_MS
                            else -> CLAUSE_PAUSE_MS
                        }
                    }
                val kind =
                    if (isLastClause && startsWithSource) TtsSegmentKind.SOURCE
                    else TtsSegmentKind.SENTENCE
                out += TtsSegment(clauseText, pause, kind)
            }
        }
    }

    private fun splitSentences(text: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            current.append(ch)
            if (ch in terminalPunctuation) {
                var next = index + 1
                while (
                    next < text.length &&
                        (text[next] in terminalPunctuation || text[next] in closingCharacters)
                ) {
                    current.append(text[next])
                    next++
                }
                val boundary =
                    next >= text.length ||
                        text[next].isWhitespace() ||
                        ch in cjkTerminalPunctuation
                val isAbbreviation =
                    ch == '.' && isAbbreviationAt(text, index)
                if (boundary && !isAbbreviation) {
                    val sentence = current.toString().trim()
                    if (sentence.isNotEmpty()) result += sentence
                    current.clear()
                }
                index = next
                continue
            }
            index++
        }
        val remainder = current.toString().trim()
        if (remainder.isNotEmpty()) result += remainder
        return result
    }

    private fun isAbbreviationAt(text: String, periodIndex: Int): Boolean {
        var start = periodIndex - 1
        while (start >= 0 && !text[start].isWhitespace() && text[start] !in "(\"'“‘[") {
            start--
        }
        val token = text.substring(start + 1, periodIndex).trim()
        if (token.isEmpty()) return false
        val lower = token.lowercase()
        if (lower in abbreviations) return true
        if (token.length == 1 && token[0].isUpperCase()) return true
        if (Regex("""^(?:[A-Za-z]\.)+[A-Za-z]$""").matches(token)) return true
        return false
    }

    private fun splitClauses(sentence: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var index = 0
        while (index < sentence.length) {
            val ch = sentence[index]
            current.append(ch)
            if (ch == ':' || ch == ';') {
                val next = index + 1
                if (next >= sentence.length || sentence[next].isWhitespace()) {
                    val piece = current.toString().trim()
                    if (piece.isNotEmpty()) parts += piece
                    current.clear()
                }
            }
            index++
        }
        val remainder = current.toString().trim()
        if (remainder.isNotEmpty()) parts += remainder
        if (parts.isEmpty()) return emptyList()

        val result = mutableListOf<String>()
        for (part in parts) {
            if (part.length <= MAX_CLAUSE_LENGTH) {
                result += part
            } else {
                result += splitLongClauseOnCommas(part)
            }
        }
        return result
    }

    private fun splitLongClauseOnCommas(text: String): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            if (text.length - start <= MAX_CLAUSE_LENGTH) {
                result += text.substring(start).trim()
                break
            }
            var splitAt = -1
            var index = start
            val upper = (start + MAX_CLAUSE_LENGTH).coerceAtMost(text.length)
            while (index < upper) {
                if (text[index] == ',') {
                    splitAt = index + 1
                }
                index++
            }
            if (splitAt <= start) {
                // fall back to the next whitespace within the limit
                index = upper.coerceAtMost(text.length - 1)
                while (index > start && !text[index - 1].isWhitespace()) index--
                splitAt = if (index > start) index else upper
            }
            result += text.substring(start, splitAt).trim()
            start = splitAt
            while (start < text.length && text[start].isWhitespace()) start++
        }
        return result.filter { it.isNotBlank() }
    }

    private fun renderInlineChildren(element: Element): String =
        renderInlineNodes(element.childNodes())

    private fun renderInlineNodes(nodes: List<Node>): String {
        val builder = StringBuilder()
        for (node in nodes) {
            builder.append(renderInlineNode(node))
        }
        return builder.toString()
    }

    private fun renderInlineNode(node: Node): String =
        when (node) {
            is TextNode -> normalizeWhitespace(node.text())
            is Element -> {
                when (node.tagName().lowercase()) {
                    "br" -> " "
                    in skipTags,
                    "img",
                    "video",
                    "audio",
                    "source" -> ""
                    "a" -> {
                        val anchorText = normalizeWhitespace(node.text()).trim()
                        if (anchorText.isEmpty()) {
                            ""
                        } else if (isDigestLink(node)) {
                            "$DIGEST_MARK$anchorText"
                        } else {
                            textFromAnchor(anchorText, node.attr("href"))
                        }
                    }
                    else -> renderInlineChildren(node)
                }
            }
            else -> ""
        }

    private fun isDigestLink(element: Element): Boolean {
        val href = element.attr("href")
        return href.startsWith(DIGEST_LINK_PREFIX)
    }

    private fun textFromAnchor(anchorText: String, href: String): String {
        if (!anchorText.startsWith("http://") && !anchorText.startsWith("https://")) {
            return anchorText
        }
        val host =
            runCatching { java.net.URI(href).host ?: java.net.URI(anchorText).host }
                .getOrNull()
                ?: return anchorText
        return host.removePrefix("www.")
    }

    private fun normalizeWhitespace(value: String): String =
        value
            .replace('\u00A0', ' ')
            .replace('\u200B', ' ')
            .replace('\uFEFF', ' ')
            .replace(Regex("[ \\t\\r\\n]+"), " ")

    private fun cleanInline(raw: String): String {
        var text = normalizeWhitespace(raw).trim()
        if (text.isEmpty()) return ""

        // Digest source links: "summary (From Publisher)." -> "summary. From Publisher."
        text =
            text.replace(
                Regex("""\s*\(\s*$DIGEST_MARK\s*([^()]+?)\s*\)\s*\.?"""),
                ". From $1.",
            )
        text = text.replace(Regex("""\s*$DIGEST_MARK\s*([^.,;!?()]+?)\s*\.?"""), ". From $1.")
        text = text.replace(DIGEST_MARK, "")

        text = text.replace(Regex("""\s+([,.;:!?])"""), "$1")
        text = text.replace(Regex("""([,;:])(?=[^\s\d])"""), "$1 ")
        text = text.replace(Regex("""\.\s*\.\s*"""), ". ")
        text = text.replace("**", "").replace("__", "")
        text = text.replace(Regex("""\s+"""), " ").trim()
        return text
    }
}
