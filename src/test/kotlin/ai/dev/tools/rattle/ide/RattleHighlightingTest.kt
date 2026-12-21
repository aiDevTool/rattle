package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.highlight.RattleColorSettingsPage
import ai.dev.tools.rattle.highlight.RattleSyntaxHighlighter
import ai.dev.tools.rattle.highlight.RtColors
import ai.dev.tools.rattle.antt.highlight.AnttColors
import ai.dev.tools.rattle.testutil.Tagged
import ai.dev.tools.rattle.testutil.lexemes
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RattleHighlightingTest : BasePlatformTestCase() {
    /** The colors that the annotator gives, as `key 'text'` in the text's order. */
    private fun semanticColors(text: String): List<String> {
        myFixture.configureByText("demo.rt", text)
        return myFixture.doHighlighting()
            .filter { it.severity == HighlightSeverity.INFORMATION && it.forcedTextAttributesKey != null }
            .sortedWith(compareBy({ it.startOffset }, { it.endOffset }))
            .map { "${it.forcedTextAttributesKey.externalName} '${text.substring(it.startOffset, it.endOffset)}'" }
    }

    /** The demo of the color settings marks each name with the color that the annotator should give it. */
    fun `test the annotator colors the demo text as its tags say`() {
        val page = RattleColorSettingsPage()
        val demo = Tagged(page.demoText)
        val tags = page.additionalHighlightingTagToDescriptorMap
        val expected = demo.ranges.map { "${tags.getValue(it.tag).externalName} '${demo.text.substring(it.start, it.end)}'" }
        assertEquals(expected.joinToString("\n"), semanticColors(demo.text).joinToString("\n"))
    }

    fun `test the demo text has no syntax error`() {
        myFixture.configureByText("demo.rt", Tagged(RattleColorSettingsPage().demoText).text)
        myFixture.checkHighlighting(false, false, false)
    }

    fun `test words that are keywords in one place`() {
        val found = semanticColors(
            """
            asm fn add() {}
            extern "C" { safe fn f(); }
            fn g<level l>(x: &pin mut T, pin y: U) where logic m {
                let p = &raw const y;
                do { a() } finally { b() }
                let pin = 1; let raw = pin; let level = raw;
            }
            macro_rules! m { () => {} }
            """.trimIndent(),
        ).filter { it.startsWith(RtColors.KEYWORD.externalName + " ") }
        assertEquals(
            listOf("asm", "safe", "level", "pin", "pin", "logic", "raw", "finally", "macro_rules", "!")
                .map { "${RtColors.KEYWORD.externalName} '$it'" },
            found,
        )
    }

    private fun lexerColors(text: String): List<Pair<String, TextAttributesKey?>> {
        val highlighter = RattleSyntaxHighlighter()
        return highlighter.highlightingLexer.lexemes(text)
            .filter { it.text.isNotBlank() }
            .map { it.text to highlighter.getTokenHighlights(it.type).lastOrNull() }
    }

    fun `test a clause is colored as antt`() {
        val colors = lexerColors("fn f(x: u8) ensures { result ≡ λ n. n -- same\n } { 1 }")
        assertEquals(
            listOf(
                "fn" to RtColors.KEYWORD,
                "f" to RtColors.IDENTIFIER,
                "(" to RtColors.PARENTHESES,
                "x" to RtColors.IDENTIFIER,
                ":" to RtColors.OPERATOR,
                "u8" to RtColors.IDENTIFIER,
                ")" to RtColors.PARENTHESES,
                "ensures" to RtColors.CONTRACT_KEYWORD,
                "{" to RtColors.BRACES,
                "result" to AnttColors.NAME,
                "≡" to AnttColors.NAME,
                "λ" to AnttColors.KEYWORD,
                "n" to AnttColors.NAME,
                "." to AnttColors.DOT,
                "n" to AnttColors.NAME,
                "-- same" to AnttColors.LINE_COMMENT,
                "}" to RtColors.BRACES,
                "{" to RtColors.BRACES,
                "1" to RtColors.NUMBER,
                "}" to RtColors.BRACES,
            ),
            colors,
        )
    }

    fun `test each token has a color`() {
        val text = Tagged(RattleColorSettingsPage().demoText).text
        val missing = lexerColors(text).filter { it.second == null }.map { it.first }
        assertEquals(emptyList<String>(), missing)
    }
}
