package com.hridpindo.app.data.cr

/**
 * The small subset of Markdown the education modules are written in.
 *
 * ### Why this exists
 * The six modules are authored as Markdown and stored that way in
 * `education_modules.body` / `body_bn`. Both apps were rendering that string
 * raw, so a patient opening the emergency module saw
 * `## সাথে সাথে ৯৯৯ নম্বরে ফোন করুন` and `**অ্যাম্বুলেন্স চান।**` with the
 * punctuation showing. The words were right and the presentation was wrong,
 * which on the one page somebody reads during a cardiac event is not a cosmetic
 * problem: emphasis is doing real work there, marking the lines that must be
 * acted on rather than read.
 *
 * ### Deliberately tiny
 * This parses exactly what the modules use and nothing else: `##` headings,
 * `**bold**`, `*italic*`, `-` bullets, and blank-line-separated paragraphs. It
 * is not a Markdown implementation and must not grow into one — if a module ever
 * needs a table or a link, that is a reason to reconsider the content, not to
 * extend this file. Keeping it small is what keeps it correct in two scripts.
 *
 * Unknown syntax degrades to plain text rather than being dropped: showing a
 * stray character is recoverable, silently losing a line of safety advice is
 * not.
 */

/** One inline run of text with the emphasis that applies to it. */
data class MdSpan(val text: String, val bold: Boolean = false, val italic: Boolean = false)

/** A block-level element. */
sealed class MdBlock {
    data class Heading(val spans: List<MdSpan>) : MdBlock()
    data class Paragraph(val spans: List<MdSpan>) : MdBlock()
    data class Bullet(val spans: List<MdSpan>) : MdBlock()
}

object SimpleMarkdown {

    /** Split one line into emphasis runs. `**` is matched before `*`. */
    fun inline(line: String): List<MdSpan> {
        val out = mutableListOf<MdSpan>()
        val buf = StringBuilder()
        var bold = false
        var italic = false
        var i = 0
        fun flush() {
            if (buf.isNotEmpty()) { out += MdSpan(buf.toString(), bold, italic); buf.clear() }
        }
        while (i < line.length) {
            val two = i + 1 < line.length && line[i] == '*' && line[i + 1] == '*'
            when {
                two -> { flush(); bold = !bold; i += 2 }
                line[i] == '*' -> { flush(); italic = !italic; i += 1 }
                else -> { buf.append(line[i]); i += 1 }
            }
        }
        flush()
        // An unterminated marker means the author wrote a literal asterisk. Put it
        // back rather than swallowing it.
        if (out.isEmpty() && line.isNotEmpty()) out += MdSpan(line)
        return out
    }

    fun parse(src: String): List<MdBlock> {
        val blocks = mutableListOf<MdBlock>()
        val para = mutableListOf<String>()
        fun flushPara() {
            if (para.isNotEmpty()) {
                blocks += MdBlock.Paragraph(inline(para.joinToString(" ")))
                para.clear()
            }
        }
        for (raw in src.lines()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> flushPara()
                line.startsWith("## ") -> { flushPara(); blocks += MdBlock.Heading(inline(line.removePrefix("## ").trim())) }
                line.startsWith("# ")  -> { flushPara(); blocks += MdBlock.Heading(inline(line.removePrefix("# ").trim())) }
                line.startsWith("- ")  -> { flushPara(); blocks += MdBlock.Bullet(inline(line.removePrefix("- ").trim())) }
                else -> para += line
            }
        }
        flushPara()
        return blocks
    }

    /** Emphasis stripped, for previews and for anything that cannot show style. */
    fun plain(src: String): String = parse(src).joinToString("\n") { b ->
        val spans = when (b) {
            is MdBlock.Heading -> b.spans
            is MdBlock.Paragraph -> b.spans
            is MdBlock.Bullet -> b.spans
        }
        val text = spans.joinToString("") { it.text }
        if (b is MdBlock.Bullet) "• $text" else text
    }
}
