package ai.dev.tools.rattle.macros

import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** What the code means once its macros are run: the names that they declare, and the types of their calls. */
class RtMacroExpansionTest : BasePlatformTestCase() {
    private fun type(text: String, name: String = "it"): String {
        val file = myFixture.configureByText("lib.rt", text.trimIndent())
        val binding = PsiTreeUtil.collectElementsOfType(file, RtBindingPat::class.java).firstOrNull { it.name == name }
            ?: error("no variable '$name'")
        return RtTyping.typeOfBinding(binding).render()
    }

    /** What the name at the caret means. */
    private fun target(text: String): PsiElement? {
        myFixture.configureByText("lib.rt", text.trimIndent())
        val reference = myFixture.file.findReferenceAt(myFixture.caretOffset) ?: error("no reference at the caret")
        return (reference as? PsiPolyVariantReference)?.multiResolve(false)?.firstOrNull()?.element ?: reference.resolve()
    }

    fun `test an expression's type`() {
        assertEquals(
            "u16",
            type(
                """
                macro_rules! twice { (${'$'}e:expr) => { ${'$'}e + ${'$'}e }; }
                fn f(a: u16) { let it = twice!(a); }
                """,
            ),
        )
    }

    fun `test a call sees the variables around it`() {
        assertEquals(
            "bool",
            type(
                """
                macro_rules! same { (${'$'}a:ident) => { ${'$'}a == other }; }
                fn f(x: u8, other: u8) { let it = same!(x); }
                """,
            ),
        )
    }

    fun `test statements, of which the last is the value`() {
        assertEquals(
            "u32",
            type(
                """
                macro_rules! widened { (${'$'}e:expr) => { let wide = ${'$'}e as u32; wide }; }
                fn f(a: u8) { let it = widened!(a); }
                """,
            ),
        )
    }

    fun `test a macro that calls a macro`() {
        assertEquals(
            "u8",
            type(
                """
                macro_rules! inner { (${'$'}e:expr) => { ${'$'}e }; }
                macro_rules! outer { (${'$'}e:expr) => { inner!(${'$'}e) }; }
                fn f(a: u8) { let it = outer!(a); }
                """,
            ),
        )
    }

    fun `test a macro that calls itself ends`() {
        assertEquals(
            "<unknown>",
            type(
                """
                macro_rules! again { (${'$'}e:expr) => { again!(${'$'}e) }; }
                fn f(a: u8) { let it = again!(a); }
                """,
            ).let { if (it == "?" || it == "_" || it.contains("unknown")) "<unknown>" else it },
        )
    }

    fun `test a function that a macro declares`() {
        val found = target(
            """
            macro_rules! getter { (${'$'}n:ident) => { fn ${'$'}n() -> u8 { 1 } }; }
            getter!(one);
            fn f() { o<caret>ne(); }
            """,
        )
        assertTrue(found is RtFunction)
        assertEquals("one", (found as RtNamedElement).name)
        assertEquals("getter!(one);", found.navigationElement.text)
    }

    fun `test the type of a function that a macro declares`() {
        assertEquals(
            "u64",
            type(
                """
                macro_rules! getter { (${'$'}n:ident, ${'$'}t:ty) => { fn ${'$'}n() -> ${'$'}t { loop {} } }; }
                getter!(one, u64);
                fn f() { let it = one(); }
                """,
            ),
        )
    }

    fun `test a method of an impl that a macro writes`() {
        assertEquals(
            "u16",
            type(
                """
                struct Meter(u16);
                macro_rules! unwrapping { (${'$'}(${'$'}t:ident => ${'$'}inner:ty),*) => { ${'$'}(impl ${'$'}t { fn get(&self) -> ${'$'}inner { self.0 } })* }; }
                unwrapping!(Meter => u16);
                fn f(m: Meter) { let it = m.get(); }
                """,
            ),
        )
    }

    fun `test a method that a macro writes inside an impl`() {
        assertEquals(
            "bool",
            type(
                """
                struct Flags(u8);
                macro_rules! flag { (${'$'}n:ident, ${'$'}bit:literal) => { fn ${'$'}n(&self) -> bool { self.0 & ${'$'}bit != 0 } }; }
                impl Flags {
                    flag!(is_open, 1);
                    flag!(is_full, 2);
                }
                fn f(flags: Flags) { let it = flags.is_full(); }
                """,
            ),
        )
    }

    fun `test methods of a primitive type that a macro writes`() {
        assertEquals(
            "u16",
            type(
                """
                macro_rules! integers { (${'$'}(${'$'}t:ident)*) => { ${'$'}(impl ${'$'}t { fn doubled(self) -> ${'$'}t { self * 2 } })* }; }
                integers!(u8 u16 u32);
                fn f(a: u16) { let it = a.doubled(); }
                """,
            ),
        )
    }

    fun `test a struct that a macro declares`() {
        assertEquals(
            "Pair",
            type(
                """
                macro_rules! record { (${'$'}n:ident { ${'$'}(${'$'}f:ident: ${'$'}t:ty),* }) => { struct ${'$'}n { ${'$'}(${'$'}f: ${'$'}t),* } impl ${'$'}n { fn new() -> ${'$'}n { loop {} } } }; }
                record!(Pair { left: u8, right: u8 });
                fn f() { let it = Pair::new(); }
                """,
            ),
        )
    }

    fun `test a type that a macro stands for`() {
        assertEquals(
            "u32",
            type(
                """
                macro_rules! word { () => { u32 }; }
                fn make() -> word!() { 0 }
                fn f() { let it = make(); }
                """,
            ),
        )
    }

    fun `test a name in an expansion means what it would at the call`() {
        val file = myFixture.configureByText(
            "lib.rt",
            """
            macro_rules! call { (${'$'}f:ident) => { ${'$'}f() }; }
            fn helper() -> u8 { 1 }
            fn f() { let it = call!(helper); }
            """.trimIndent(),
        )
        val call = PsiTreeUtil.collectElements(file) { it.node.elementType === RtElementTypes.MACRO_EXPR }.single()
        val expansion = RtMacroExpansions.of(call) ?: error("no expansion")
        assertEquals("helper()", expansion.text)
        val name = expansion.file.findElementAt(expansion.file.text.indexOf("helper"))!!
        assertEquals(file.text.indexOf("helper);"), expansion.originOf(name.textOffset))
        assertEquals(-1, expansion.originOf(name.textOffset + "helper".length))
    }

    fun `test a call of no macro of the code has no expansion`() {
        val file = myFixture.configureByText("lib.rt", "fn f() { let it = unknown!(1); }")
        val call = PsiTreeUtil.collectElements(file) { it.node.elementType === RtElementTypes.MACRO_EXPR }.single()
        assertNull(RtMacroExpansions.of(call))
    }
}
