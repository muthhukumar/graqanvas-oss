package com.muthukumar.graqanvas.domain

/**
 * A page card's body: long-form notes in a light Markdown that both people and agents can write.
 *
 *   ## Section            a heading (#, ## or ###)
 *   - Term: meaning       an entry (a list item with a short term before ":" or " — ")
 *   - plain bullet        a bullet (indent with two spaces to nest)
 *   1. step               a numbered step
 *   > takeaway            a callout
 *   anything else         a paragraph (blank line between paragraphs); **bold** works inline
 *
 * The card's [Card.text] stays the short title the canvas shows; the body is read in the reader.
 */
object Page {
    sealed interface Block
    data class Heading(val text: String, val level: Int) : Block
    data class Entry(val term: String, val meaning: String) : Block
    data class Bullet(val text: String, val depth: Int) : Block
    data class Step(val number: Int, val text: String) : Block
    data class Callout(val text: String) : Block
    data class Paragraph(val text: String) : Block

    data class Stats(val sections: Int, val entries: Int, val words: Int)

    private val heading = Regex("^(#{1,3})\\s+(.+)$")
    private val bullet = Regex("^([-*•])\\s+(.+)$")
    private val step = Regex("^(\\d{1,3})[.)]\\s+(.+)$")
    /** "Term: meaning", "**Term**: meaning", "Term — meaning". The term is short (≤ 6 words) with no sentence punctuation. */
    private val entry = Regex("^(?:\\*\\*)?([^:.,;!?*]{1,48}?)(?:\\*\\*)?\\s*(?::|\\s[—–]\\s)\\s*(.+)$")
    private fun termOf(item: String): Pair<String, String>? =
        entry.matchEntire(item)?.let { it.groupValues[1].trim() to it.groupValues[2].trim() }?.takeIf { it.first.split(' ').size <= 6 }

    fun parse(body: String): List<Block> {
        val out = ArrayList<Block>()
        val para = StringBuilder()
        fun flush() { if (para.isNotEmpty()) { out += Paragraph(para.toString()); para.clear() } }
        var inCallout = false // consecutive "> " lines make one callout
        for (raw in body.lines()) {
            val line = raw.trimEnd()
            val t = line.trimStart()
            val indent = (line.length - t.length) / 2
            val h = heading.matchEntire(t)
            val b = bullet.matchEntire(t)
            val s = step.matchEntire(t)
            when {
                t.isEmpty() -> { flush(); inCallout = false; continue }
                h != null -> { flush(); out += Heading(h.groupValues[2].trim(), h.groupValues[1].length) }
                b != null -> {
                    flush()
                    val item = b.groupValues[2].trim()
                    val e = if (indent == 0) termOf(item) else null
                    out += if (e != null) Entry(e.first, e.second) else Bullet(item, indent.coerceAtMost(3))
                }
                s != null -> { flush(); out += Step(s.groupValues[1].toInt(), s.groupValues[2].trim()) }
                t.startsWith(">") -> {
                    flush()
                    val text = t.removePrefix(">").trim()
                    val last = out.lastOrNull()
                    if (inCallout && last is Callout) out[out.lastIndex] = Callout(last.text + "\n" + text) else out += Callout(text)
                    inCallout = true
                    continue
                }
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(t) }
            }
            inCallout = false
        }
        flush()
        return out
    }

    fun stats(body: String): Stats {
        val blocks = parse(body)
        return Stats(
            sections = blocks.count { it is Heading },
            entries = blocks.count { it is Entry || it is Bullet || it is Step },
            words = body.split(Regex("\\s+")).count { it.any(Char::isLetterOrDigit) },
        )
    }

    /** The canvas card's second line: "2 sections · 10 entries", or the word count for prose. */
    fun summary(body: String): String {
        val s = stats(body)
        val parts = listOfNotNull(
            s.sections.takeIf { it > 1 }?.let { "$it sections" },
            s.entries.takeIf { it > 0 }?.let { if (it == 1) "1 entry" else "$it entries" },
        )
        return parts.ifEmpty { listOf(if (s.words == 1) "1 word" else "${s.words} words") }.joinToString(" · ")
    }

    /** Splits `**bold**` runs: (text, bold) pieces in order. */
    fun inline(text: String): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>()
        var i = 0
        while (i < text.length) {
            val open = text.indexOf("**", i)
            val close = if (open >= 0) text.indexOf("**", open + 2) else -1
            if (open < 0 || close < 0) { out += text.substring(i) to false; break }
            if (open > i) out += text.substring(i, open) to false
            if (close > open + 2) out += text.substring(open + 2, close) to true
            i = close + 2
        }
        return out
    }
}
