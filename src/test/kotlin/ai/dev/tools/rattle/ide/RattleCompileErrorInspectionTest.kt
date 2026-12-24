package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.inspections.RattleCompileErrorInspection
import ai.dev.tools.rattle.macros.RtMacroExpansions
import ai.dev.tools.rattle.psi.RtPath
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RattleCompileErrorInspectionTest : BasePlatformTestCase() {
    private val D = "$"
    private val macro = "macro_rules! compile_error { (${D}message:expr ${D}(,)?) => { builtin # compile_error }; }"

    private fun check(text: String) {
        myFixture.enableInspections(RattleCompileErrorInspection())
        myFixture.configureByText("lib.rt", macro + "\n" + text.trimIndent())
        myFixture.checkHighlighting(true, false, true)
    }

    fun `test a call of compile_error`() = check(
        """
        <error descr="This expands to a 'compile_error!': not here">compile_error</error>!("not here");
        fn f() { <error descr="This expands to a 'compile_error!': nor here">compile_error</error>!("nor here"); }
        """,
    )

    fun `test a macro whose rule refuses its input`() = check(
        """
        macro_rules! uses {
            (super ${D}(${D}rest:tt)*) => { compile_error!("a path in `uses` can't start with `super`"); };
            (${D}(${D}rest:tt)*) => { fn used() {} };
        }
        macro_rules! outer { (${D}(${D}all:tt)*) => { uses!(${D}(${D}all)*); }; }
        uses!(crate::a);
        <error descr="This expands to a 'compile_error!': a path in `uses` can't start with `super`">uses</error>!(super::a);
        <error descr="This expands to a 'compile_error!': a path in `uses` can't start with `super`">outer</error>!(super::a);
        """,
    )

    fun `test nothing under a condition`() = check(
        """
        #[cfg(not(target_os = "linux"))]
        compile_error!("only Linux");
        #[cfg(not(target_os = "linux"))]
        mod other { fn f() { compile_error!("only Linux"); } }
        """,
    )

    // The other rules that this release runs

    fun `test the derive of Debug writes an impl that parses`() {
        myFixture.configureByText(
            "lib.rt",
            """
            mod fmt { pub trait Debug { fn fmt(&self, f: &mut Formatter<'_>) -> Result; } pub struct Formatter<'a> { a: &'a u8 } pub type Result = u8; }
            macro_rules! Debug { derive() (${D}item:item) => { builtin # derive_debug ${D}crate::fmt }; }
            #[derive(Debug)]
            pub struct Pair<'a, T: Iterator = Empty, const N: usize>(&'a T::Item, [u8; N]) where T: 'a;
            #[derive(Debug)]
            enum Shape<T> { Dot, Circle(T), Square { side: T }, Empty() }
            #[derive(Debug)]
            struct Unit;
            """.trimIndent(),
        )
        val names = PsiTreeUtil.collectElementsOfType(myFixture.file, RtPath::class.java).filter { it.text == "Debug" }
        assertEquals(3, names.size)
        for (name in names) {
            val expansion = RtMacroExpansions.ofDerive(name) ?: error("no expansion at ${name.parent.parent.text}")
            assertEquals(expansion.text, emptyList<String>(), PsiTreeUtil.collectElementsOfType(expansion.file, PsiErrorElement::class.java).map { it.errorDescription })
        }
    }
}
