package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.hints.RattleParameterInfoHandler
import ai.dev.tools.rattle.ide.hints.RattleParameters
import com.intellij.psi.PsiElement
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.utils.parameterInfo.MockCreateParameterInfoContext
import com.intellij.testFramework.utils.parameterInfo.MockParameterInfoUIContext
import com.intellij.testFramework.utils.parameterInfo.MockUpdateParameterInfoContext

class RattleParameterInfoTest : BasePlatformTestCase() {
    private val handler = RattleParameterInfoHandler()

    /**
     * What the hint at the caret shows, with the parameter of the caret between `[` and `]`; null when
     * there is no hint.
     */
    private fun hint(text: String): String? {
        myFixture.configureByText("lib.rt", text.trimIndent())
        val create = MockCreateParameterInfoContext(myFixture.editor, myFixture.file)
        val owner = handler.findElementForParameterInfo(create) ?: return null
        handler.showParameterInfo(owner, create)
        val update = MockUpdateParameterInfoContext(myFixture.editor, myFixture.file)
        val again = handler.findElementForUpdatingParameterInfo(update)
        assertSame(owner, again)
        update.parameterOwner = owner
        handler.updateParameterInfo(owner, update)
        return create.itemsToShow!!.joinToString(" | ") { item ->
            val ui = MockParameterInfoUIContext<PsiElement>(owner)
            ui.currentParameterIndex = update.currentParameter
            handler.updateUI(item as RattleParameters, ui)
            val shown = ui.text
            if (ui.highlightStart == ui.highlightEnd) shown
            else shown.substring(0, ui.highlightStart) + "[" + shown.substring(ui.highlightStart, ui.highlightEnd) + "]" + shown.substring(ui.highlightEnd)
        }
    }

    fun `test the first parameter`() =
        assertEquals("[x: u8], y: u16", hint("fn max(x: u8, y: u16) {}\nfn f() { max(<caret>) }"))

    fun `test the second parameter`() =
        assertEquals("x: u8, [y: u16]", hint("fn max(x: u8, y: u16) {}\nfn f() { max(1, <caret>) }"))

    fun `test the caret in an argument`() =
        assertEquals("[x: u8], y: u16", hint("fn max(x: u8, y: u16) {}\nfn f() { max(1<caret>0, 2) }"))

    fun `test past the last parameter nothing is marked`() =
        assertEquals("x: u8, y: u16", hint("fn max(x: u8, y: u16) {}\nfn f() { max(1, 2, <caret>) }"))

    fun `test a function without parameters`() = assertEquals("<no parameters>", hint("fn now() {}\nfn f() { now(<caret>) }"))

    fun `test a call that is not closed`() =
        assertEquals("x: u8, [y: u16]", hint("fn max(x: u8, y: u16) {}\nfn f() { max(1, <caret>"))

    fun `test a method leaves self out`() = assertEquals(
        "[by: u8], times: u8",
        hint(
            """
            struct Point { x: u8 }
            impl Point { fn scale(&mut self, by: u8, times: u8) {} }
            fn f(mut p: Point) { p.scale(<caret>) }
            """,
        ),
    )

    fun `test a method called through its type has self`() = assertEquals(
        "&mut self, [by: u8]",
        hint(
            """
            struct Point { x: u8 }
            impl Point { fn scale(&mut self, by: u8) {} }
            fn f(mut p: Point) { Point::scale(&mut p, <caret>) }
            """,
        ),
    )

    fun `test an associated function`() = assertEquals(
        "[x: u8], y: u8",
        hint(
            """
            struct Point { x: u8 }
            impl Point { fn new(x: u8, y: u8) -> Point { todo!() } }
            fn f() { Point::new(<caret>) }
            """,
        ),
    )

    fun `test a tuple struct`() =
        assertEquals("u8, [pub u16]", hint("struct Pair(u8, pub u16);\nfn f() { Pair(1, <caret>) }"))

    fun `test a tuple variant`() =
        assertEquals("[u8], Light", hint("enum Light { Dim(u8, Light), Off }\nfn f() { Light::Dim(<caret>) }"))

    fun `test the inner call wins`() = assertEquals(
        "[n: u8]",
        hint("fn outer(a: u8, b: u8) {}\nfn inner(n: u8) -> u8 { n }\nfn f() { outer(1, inner(<caret>)) }"),
    )

    fun `test the outer call after the inner one`() = assertEquals(
        "a: u8, [b: u8]",
        hint("fn outer(a: u8, b: u8) {}\nfn inner(n: u8) -> u8 { n }\nfn f() { outer(1, inner(2)<caret>) }"),
    )

    fun `test commas of an inner call are not counted`() = assertEquals(
        "a: u8, [b: u8]",
        hint("fn outer(a: u8, b: u8) {}\nfn two(n: u8, m: u8) -> u8 { n }\nfn f() { outer(two(1, 2), <caret>) }"),
    )

    fun `test a parameter with a pattern and a long type`() = assertEquals(
        "[(a, b): (u8, u8)], rest: &mut [u8]",
        hint("fn f((a, b): (u8, u8), rest:   &mut [u8]) {}\nfn g() { f(<caret>) }"),
    )

    fun `test no hint for an unknown callee`() = assertNull(hint("fn f() { unknown(<caret>) }"))

    fun `test no hint outside a call`() {
        assertNull(hint("fn max(x: u8) {}\nfn f() { max(1)<caret>; }"))
        assertNull(hint("fn max(x: u8) {}\nfn f() { max<caret>(1); }"))
        assertNull(hint("fn max(x: u8) {}\nfn f() { <caret> }"))
    }

    fun `test no hint for a closure's call`() = assertNull(hint("fn f() { let g = |x: u8| x; (g)(<caret>) }"))

    fun `test the range of a parameter`() {
        val parameters = RattleParameters(listOf("a: u8", "bc: u16", "d: bool"))
        assertEquals("a: u8, bc: u16, d: bool", parameters.text)
        assertEquals("a: u8", parameters.range(0).substring(parameters.text))
        assertEquals("bc: u16", parameters.range(1).substring(parameters.text))
        assertEquals("d: bool", parameters.range(2).substring(parameters.text))
        assertTrue(parameters.range(3).isEmpty)
        assertTrue(parameters.range(-1).isEmpty)
    }
}
