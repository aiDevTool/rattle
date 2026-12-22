package ai.dev.tools.rattle.macros

import ai.dev.tools.rattle.ide.macros.RattleMacroText
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** What a person sees of a macro's expansion: the text that is shown, and the call replaced by it. */
class RattleMacroActionsTest : BasePlatformTestCase() {
    private val d = "$"

    private fun shown(text: String, recursive: Boolean = true): String? {
        myFixture.configureByText("lib.rt", text.trimIndent())
        val call = RattleMacroText.callAt(myFixture.file, myFixture.caretOffset) ?: return null
        val expansion = RtMacroExpansions.of(call)!!
        return RattleMacroText.indented(project, expansion.kind, RattleMacroText.of(call, recursive)!!)
    }

    private fun expand(before: String, after: String) {
        myFixture.configureByText("lib.rt", before.trimIndent())
        val action = myFixture.availableIntentions.firstOrNull { it.text.startsWith("Expand ") } ?: error("no intention")
        myFixture.launchAction(action)
        myFixture.checkResult(after.trimIndent())
    }

    fun `test an expression's expansion`() {
        assertEquals(
            "a + a",
            shown(
                """
                macro_rules! twice { (${d}e:expr) => { ${d}e + ${d}e }; }
                fn f(a: u8) -> u8 { tw<caret>ice!(a) }
                """,
            ),
        )
    }

    fun `test the macros in an expansion are run too`() {
        val text = """
            macro_rules! twice { (${d}e:expr) => { ${d}e + ${d}e }; }
            macro_rules! four { (${d}e:expr) => { twice!(twice!(${d}e)) }; }
            fn f(a: u8) -> u8 { fo<caret>ur!(a) }
        """
        assertEquals("(a + a) + (a + a)", shown(text))
        assertEquals("twice!(twice!(a))", shown(text, recursive = false))
    }

    fun `test items are shown with their lines indented`() {
        assertEquals(
            "impl Meter {\n    fn get(&self) -> u16 {\n        self.0\n    }\n}",
            shown(
                """
                struct Meter(u16);
                macro_rules! getter {
                    (${d}t:ident, ${d}inner:ty) => {
                        impl ${d}t {
                            fn get(&self) -> ${d}inner {
                                self.0
                            }
                        }
                    };
                }
                get<caret>ter!(Meter, u16);
                """,
            ),
        )
    }

    fun `test statements are shown as statements`() {
        assertEquals(
            "let wide = a as u32; wide",
            shown(
                """
                macro_rules! widened { (${d}e:expr) => { let wide = ${d}e as u32; wide }; }
                fn f(a: u8) { let it = wide<caret>ned!(a); }
                """,
            ),
        )
    }

    fun `test no expansion where the caret is at no call`() {
        assertNull(shown("macro_rules! m { () => { 1 }; }\nfn f() -> u8 { 2<caret> }"))
        assertNull(shown("fn f() { unk<caret>nown!(); }"))
    }

    fun `test replace a call with its expansion`() = expand(
        """
        macro_rules! twice { (${d}e:expr) => { ${d}e + ${d}e }; }
        fn f(a: u8) -> u8 { tw<caret>ice!(a) }
        """,
        """
        macro_rules! twice { (${d}e:expr) => { ${d}e + ${d}e }; }
        fn f(a: u8) -> u8 { a + a }
        """,
    )

    fun `test statements replace a call in braces`() = expand(
        """
        macro_rules! widened { (${d}e:expr) => { let wide = ${d}e as u32; wide }; }
        fn f(a: u8) { let it = wide<caret>ned!(a); }
        """,
        """
        macro_rules! widened { (${d}e:expr) => { let wide = ${d}e as u32; wide }; }
        fn f(a: u8) { let it = { let wide = a as u32; wide }; }
        """,
    )

    fun `test an item's call is replaced with its semicolon`() = expand(
        """
        macro_rules! getter { (${d}n:ident) => { fn ${d}n() -> u8 { 1 } }; }
        get<caret>ter!(one);
        """,
        """
        macro_rules! getter { (${d}n:ident) => { fn ${d}n() -> u8 { 1 } }; }
        fn one() -> u8 { 1 }
        """,
    )

    fun `test no replacing from inside the arguments`() {
        myFixture.configureByText("lib.rt", "macro_rules! twice { (${d}e:expr) => { ${d}e + ${d}e }; }\nfn f(a: u8) -> u8 { twice!(<caret>a) }")
        assertTrue(myFixture.availableIntentions.none { it.text.startsWith("Expand ") })
    }
}
