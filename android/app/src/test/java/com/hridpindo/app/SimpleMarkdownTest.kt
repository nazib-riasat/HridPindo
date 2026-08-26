package com.hridpindo.app

import com.hridpindo.app.data.cr.MdBlock
import com.hridpindo.app.data.cr.SimpleMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The education modules' Markdown.
 *
 * The load-bearing test is the last one: nothing may be dropped. A renderer that
 * silently loses a line is far worse than one that shows a stray asterisk, and
 * the content this parses includes the page a patient reads during a heart
 * attack.
 */
class SimpleMarkdownTest {

    @Test
    fun headings_lose_their_hashes() {
        val b = SimpleMarkdown.parse("## Call 999 immediately")
        assertEquals(1, b.size)
        assertTrue(b[0] is MdBlock.Heading)
        assertEquals("Call 999 immediately", (b[0] as MdBlock.Heading).spans.joinToString("") { it.text })
    }

    @Test
    fun bold_becomes_emphasis_not_asterisks() {
        val spans = SimpleMarkdown.inline("**999 is free**, works from any phone.")
        assertEquals("999 is free", spans[0].text)
        assertTrue(spans[0].bold)
        assertTrue(spans[1].text.startsWith(","))
        assertTrue(!spans[1].bold)
    }

    @Test
    fun bullets_are_their_own_block() {
        val b = SimpleMarkdown.parse("- chest discomfort of any kind\n- dizziness")
        assertEquals(2, b.size)
        assertTrue(b.all { it is MdBlock.Bullet })
    }

    @Test
    fun a_blank_line_separates_paragraphs_and_a_single_newline_does_not() {
        val b = SimpleMarkdown.parse("one line\nstill the same paragraph\n\na second paragraph")
        assertEquals(2, b.count { it is MdBlock.Paragraph })
    }

    /** Bengali has no ASCII word characters; a parser keyed on them would drop
     *  the entire Bangla curriculum while passing every English test. */
    @Test
    fun bangla_parses_exactly_like_english() {
        val b = SimpleMarkdown.parse("## সাথে সাথে ৯৯৯ নম্বরে ফোন করুন\n\n**অ্যাম্বুলেন্স চান।** এখনই।\n\n- বুকে ব্যথা")
        assertTrue(b[0] is MdBlock.Heading)
        assertEquals("সাথে সাথে ৯৯৯ নম্বরে ফোন করুন", (b[0] as MdBlock.Heading).spans.joinToString("") { it.text })
        assertTrue((b[1] as MdBlock.Paragraph).spans.first().bold)
        assertTrue(b[2] is MdBlock.Bullet)
    }

    @Test
    fun an_unclosed_marker_keeps_the_text_rather_than_eating_it() {
        assertTrue(SimpleMarkdown.inline("2 * 3 = 6").joinToString("") { it.text }.contains("3 = 6"))
    }

    /** THE property. Every word of the source must survive to the output. */
    @Test
    fun no_content_is_ever_dropped() {
        val src = """
            This is the most important thing you will read here.

            ## Call 999 immediately

            **999 is free, works from any phone, and runs day and night.** Ask for an ambulance.

            - **Chest pain** that does not ease with rest
            - Fainting, or feeling you are about to faint

            Do not wait to see if it passes.
        """.trimIndent()
        val rendered = SimpleMarkdown.parse(src).joinToString(" ") { b ->
            when (b) {
                is MdBlock.Heading -> b.spans
                is MdBlock.Paragraph -> b.spans
                is MdBlock.Bullet -> b.spans
            }.joinToString("") { it.text }
        }
        listOf("999 is free", "Ask for an ambulance", "Chest pain", "does not ease with rest",
               "Fainting", "Do not wait to see if it passes", "most important thing")
            .forEach { assertTrue("dropped: $it", rendered.contains(it)) }
        assertTrue("markdown syntax leaked through", !rendered.contains("**") && !rendered.contains("## "))
    }

    @Test
    fun plain_rendering_strips_syntax_and_marks_bullets() {
        val p = SimpleMarkdown.plain("## Heading\n\n- **bold** item")
        assertTrue(p.contains("Heading"))
        assertTrue(p.contains("• bold item"))
        assertTrue(!p.contains("*") && !p.contains("#"))
    }
}
