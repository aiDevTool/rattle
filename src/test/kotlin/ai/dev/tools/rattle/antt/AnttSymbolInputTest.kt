package ai.dev.tools.rattle.antt

import ai.dev.tools.rattle.antt.editor.AnttSymbols
import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Typing the signs of AnTT by their short names: `\to` for `→`. */
class AnttSymbolInputTest : BasePlatformTestCase() {
    private var autocomplete = true

    override fun setUp() {
        super.setUp()
        autocomplete = CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION
        CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION = false
    }

    override fun tearDown() {
        try {
            CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION = autocomplete
        } finally {
            super.tearDown()
        }
    }

    // The table

    fun `test a short name has one sign`() {
        val names = AnttSymbols.TABLE.map { it.first }
        assertEquals(names.size, names.toSet().size)
    }

    fun `test a short name has no blank and no backslash`() {
        for ((name, _) in AnttSymbols.TABLE) {
            assertTrue(name, name.isNotEmpty() && name.none { it.isWhitespace() || it == '\\' })
        }
    }

    fun `test a sign is one character that a keyboard lacks`() {
        for ((name, symbol) in AnttSymbols.TABLE) {
            assertEquals(name, 1, symbol.codePointCount(0, symbol.length))
            assertTrue(name, symbol.codePointAt(0) > 127)
        }
    }

    fun `test the signs of a name`() {
        assertEquals("→", AnttSymbols.symbol("to"))
        assertEquals("λ", AnttSymbols.symbol("lam"))
        assertEquals("≡", AnttSymbols.symbol("=="))
        assertEquals("ℕ", AnttSymbols.symbol("N"))
        assertEquals("«", AnttSymbols.symbol("<<"))
        assertEquals("₁", AnttSymbols.symbol("_1"))
        assertNull(AnttSymbols.symbol("zzz"))
        assertNull(AnttSymbols.symbol(""))
        // Upper and lower case are different names.
        assertEquals("∩", AnttSymbols.symbol("i"))
        assertEquals("𝕀", AnttSymbols.symbol("I"))
    }

    fun `test the names of a sign`() {
        assertEquals(listOf("to", "->", "r"), AnttSymbols.namesOf("→"))
        assertEmpty(AnttSymbols.namesOf("a"))
    }

    fun `test the signs that Rattle's libraries use most have a name`() {
        for (symbol in "→λ◌≡ℕ×↦₁𝓁∙≤ρ₂∷←ℓ₀⨾κ⦄⦃τℤπα⊎∗φ𝕀·¬εℝσ¹∥⊑≢⊔βℚ⊢𝟘⊥∣𝟙∈±⟨⟩γμΓΦ⊤ι∧⋆Ω▸∨↔≔⊕≃δχΔΣ".codePoints().toArray()) {
            val text = String(Character.toChars(symbol))
            assertTrue("no name for $text", AnttSymbols.namesOf(text).isNotEmpty())
        }
    }

    fun `test where a short name begins`() {
        assertEquals(2, AnttSymbols.startOfName("a \\to", 5))
        assertEquals(2, AnttSymbols.startOfName("a \\to b", 5))
        assertEquals(2, AnttSymbols.startOfName("a \\", 3))
        assertEquals(0, AnttSymbols.startOfName("\\|->", 4))
        assertEquals(2, AnttSymbols.startOfName("\\a\\b", 4))
        assertNull(AnttSymbols.startOfName("a to", 4))
        assertNull(AnttSymbols.startOfName("\\a b", 4))
        assertNull(AnttSymbols.startOfName("", 0))
    }

    // Typing

    private fun typed(file: String, before: String, keys: String): String {
        myFixture.configureByText(file, before)
        myFixture.type(keys)
        return myFixture.editor.document.text
    }

    fun `test a space after a short name writes its sign`() {
        assertEquals("f : ℕ → ", typed("A.antt", "f : ℕ <caret>", "\\to "))
        assertEquals("f = λ ", typed("A.antt", "f = <caret>", "\\lam "))
        assertEquals("a ≡ b", typed("A.antt", "a <caret>b", "\\== "))
        assertEquals("x₁ ", typed("A.antt", "x<caret>", "\\_1 "))
    }

    fun `test the sign is written amid a line`() {
        assertEquals("f : ℕ →  ℕ", typed("A.antt", "f : ℕ <caret> ℕ", "\\to "))
    }

    fun `test an unknown short name stays`() {
        assertEquals("f : \\zzz ", typed("A.antt", "f : <caret>", "\\zzz "))
        assertEquals("f : \\ ", typed("A.antt", "f : <caret>", "\\ "))
    }

    fun `test a word without a backslash stays`() {
        assertEquals("to ", typed("A.antt", "<caret>", "to "))
    }

    fun `test a quoted text keeps its backslashes`() {
        assertEquals("s = \"a\\to b\"", typed("A.antt", "s = \"a<caret>b\"", "\\to "))
    }

    fun `test a comment takes signs`() {
        assertEquals("-- maps a → b", typed("A.antt", "-- maps a <caret>b", "\\to "))
    }

    fun `test a clause takes signs`() {
        assertEquals(
            "fn f(n: u32)\n    requires { n ≤ 9 }\n{}",
            typed("lib.rt", "fn f(n: u32)\n    requires { n <caret>9 }\n{}", "\\le "),
        )
        assertEquals(
            "fn f(n: u32)\n    requires { ¬ }\n{}",
            typed("lib.rt", "fn f(n: u32)\n    requires {<caret>}\n{}", " \\not "),
        )
    }

    fun `test Rattle's own code takes none`() {
        assertEquals("fn f() { let s = \\to ; }", typed("lib.rt", "fn f() { let s = <caret>; }", "\\to "))
        assertEquals("fn f() { let s = \"\\to \"; }", typed("lib.rt", "fn f() { let s = \"<caret>\"; }", "\\to "))
    }

    fun `test another kind of file takes none`() {
        assertEquals("a \\to ", typed("a.txt", "a <caret>", "\\to "))
    }

    // The list

    private fun variants(file: String, text: String): List<String> {
        myFixture.configureByText(file, text)
        return myFixture.completeBasic().orEmpty().map { it.lookupString }
    }

    private fun choose(file: String, before: String, name: String): String {
        myFixture.configureByText(file, before)
        val elements = myFixture.completeBasic().orEmpty()
        myFixture.lookup.currentItem = elements.firstOrNull { it.lookupString == name } ?: error("no '$name' among ${elements.map { it.lookupString }}")
        myFixture.finishLookup('\n')
        return myFixture.editor.document.text
    }

    fun `test the list after a backslash has every sign`() {
        val found = variants("A.antt", "area : ℕ\nf : ℕ \\<caret>")
        assertEquals(AnttSymbols.TABLE.map { "\\" + it.first }.toSet(), found.toSet())
        assertFalse("area" in found)
    }

    fun `test the list by the letters that begin a short name`() {
        assertEquals(listOf("\\lam", "\\l", "\\le", "\\lub", "\\langle", "\\lev").sorted(), variants("A.antt", "f = \\l<caret>").sorted())
    }

    fun `test the name as typed comes first`() {
        assertEquals("\\l", variants("A.antt", "f = \\l<caret>").first())
        assertEquals("\\x", variants("A.antt", "f = \\x<caret>").first())
    }

    fun `test a short name of signs`() {
        assertEquals(listOf("\\|->", "\\|", "\\||", "\\|-").sorted(), variants("A.antt", "f = \\|<caret>").sorted())
    }

    fun `test choosing a short name writes its sign`() {
        assertEquals("f : ℕ → ℕ", choose("A.antt", "f : ℕ \\t<caret> ℕ", "\\to"))
        assertEquals("f = λ", choose("A.antt", "f = \\<caret>", "\\lam"))
        assertEquals("a ↦ b", choose("A.antt", "a \\|<caret> b", "\\|->"))
    }

    fun `test the caret stands after the sign`() {
        choose("A.antt", "f : ℕ \\t<caret> ℕ", "\\to")
        myFixture.checkResult("f : ℕ →<caret> ℕ")
    }

    fun `test a sign of two code units`() {
        choose("A.antt", "f {\\el<caret>}", "\\ell")
        myFixture.checkResult("f {𝓁<caret>}")
    }

    fun `test the list in a clause`() {
        assertEquals(
            "fn f(n: u32)\n    requires { n ≤ 9 }\n{}",
            choose("lib.rt", "fn f(n: u32)\n    requires { n \\l<caret> 9 }\n{}", "\\le"),
        )
    }

    fun `test the list at the start of a clause`() {
        val found = variants("lib.rt", "fn f(n: u32)\n    requires {\\no<caret>}\n{}")
        assertEquals(listOf("\\not"), found)
    }

    fun `test no list of signs in Rattle's own code`() {
        val found = variants("lib.rt", "fn f() { let s = \\t<caret>; }")
        assertFalse(found.toString(), "\\to" in found)
    }

    fun `test no list of signs in a quoted text`() {
        val found = variants("A.antt", "s = \"a\\t<caret>\"")
        assertFalse(found.toString(), "\\to" in found)
    }

    fun `test a name of the file is still offered without a backslash`() {
        val found = variants("A.antt", "area : ℕ\nf = ar<caret>")
        assertTrue(found.toString(), "area" in found)
    }
}
