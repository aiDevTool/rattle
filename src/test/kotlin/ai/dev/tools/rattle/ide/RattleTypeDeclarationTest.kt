package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.navigation.RattleTypeDeclarationProvider
import ai.dev.tools.rattle.psi.RtNamedElement
import com.intellij.codeInsight.navigation.actions.GotoTypeDeclarationAction
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RattleTypeDeclarationTest : BasePlatformTestCase() {
    /** The name of the type that Go to Type Declaration finds at the caret. */
    private fun typeAt(text: String): String? {
        myFixture.configureByText("lib.rt", text.trimIndent())
        val found = GotoTypeDeclarationAction.findSymbolType(myFixture.editor, myFixture.caretOffset)
        return (found as? RtNamedElement)?.let { "${it.kind} ${it.name}" }
    }

    private val shapes = "struct Point { x: u8 }\nenum Light { On, Off }\ntrait Area {}\ntype Pair = (u8, u8);\n"

    fun `test a parameter`() = assertEquals("struct Point", typeAt(shapes + "fn f(p: Point) { <caret>p; }"))

    fun `test a parameter by reference`() = assertEquals("struct Point", typeAt(shapes + "fn f(p: &mut Point) { <caret>p; }"))

    fun `test a parameter at its declaration`() = assertEquals("struct Point", typeAt(shapes + "fn f(<caret>p: Point) {}"))

    fun `test a variable with a written type`() =
        assertEquals("enum Light", typeAt(shapes + "fn f() { let l: Light = make(); <caret>l; }"))

    fun `test a variable of a literal`() =
        assertEquals("struct Point", typeAt(shapes + "fn f() { let p = Point { x: 1 }; <caret>p; }"))

    fun `test a variable of a call`() =
        assertEquals("struct Point", typeAt(shapes + "fn make() -> Point { todo!() }\nfn f() { let p = make(); <caret>p; }"))

    fun `test a variable of a variant`() =
        assertEquals("enum Light", typeAt(shapes + "fn f() { let l = Light::On; <caret>l; }"))

    fun `test a field`() = assertEquals(
        "enum Light",
        typeAt(shapes + "struct Lamp { light: Light }\nfn f(lamp: Lamp) { lamp.<caret>light; }"),
    )

    fun `test a function gives its result`() =
        assertEquals("struct Point", typeAt(shapes + "fn make() -> Point { todo!() }\nfn f() { <caret>make(); }"))

    fun `test a method gives its result`() = assertEquals(
        "enum Light",
        typeAt(shapes + "impl Point { fn light(&self) -> Light { Light::On } }\nfn f(p: Point) { p.<caret>light(); }"),
    )

    fun `test a constant and a static`() {
        assertEquals("struct Point", typeAt(shapes + "const ORIGIN: Point = Point { x: 0 };\nfn f() { <caret>ORIGIN; }"))
        assertEquals("enum Light", typeAt(shapes + "static LAMP: Light = Light::On;\nfn f() { <caret>LAMP; }"))
    }

    fun `test a variant gives its enum`() = assertEquals("enum Light", typeAt(shapes + "fn f() { Light::<caret>On; }"))

    fun `test a type parameter as a type`() {
        myFixture.configureByText("lib.rt", "fn f<T>(item: T) { <caret>item; }")
        val found = GotoTypeDeclarationAction.findSymbolType(myFixture.editor, myFixture.caretOffset)
        assertEquals("T", (found as RtNamedElement).name)
    }

    fun `test an alias`() = assertEquals("type alias Pair", typeAt(shapes + "fn f(p: Pair) { <caret>p; }"))

    fun `test nothing for a primitive type`() = assertNull(typeAt("fn f(n: u8) { <caret>n; }"))

    fun `test nothing for an unknown value`() = assertNull(typeAt("fn f() { let v = unknown(); <caret>v; }"))

    fun `test nothing for a function without a result`() = assertNull(typeAt("fn g() {}\nfn f() { <caret>g(); }"))

    fun `test a type itself has no other type`() {
        myFixture.configureByText("lib.rt", shapes)
        val point = com.intellij.psi.util.PsiTreeUtil.collectElementsOfType(myFixture.file, RtNamedElement::class.java).first { it.name == "Point" }
        assertNull(RattleTypeDeclarationProvider.typeOf(point))
    }
}
