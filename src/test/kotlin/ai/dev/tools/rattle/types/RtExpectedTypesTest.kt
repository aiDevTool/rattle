package ai.dev.tools.rattle.types

import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Numbers with no suffix: the type that the code around them asks for, and the variables that hold them. */
class RtExpectedTypesTest : BasePlatformTestCase() {
    /** The types of the literals of the text, in their order. */
    private fun literals(text: String): List<String> {
        myFixture.configureByText("lib.rt", text.trimIndent())
        return SyntaxTraverser.psiTraverser(myFixture.file).filter { it.node?.elementType === RtElementTypes.LITERAL_EXPR }.toList()
            .map { RtTyping.typeOf(it).render() }
    }

    private fun variable(text: String, name: String = "it"): String {
        myFixture.configureByText("lib.rt", text.trimIndent())
        val binding = PsiTreeUtil.findChildrenOfType(myFixture.file, RtBindingPat::class.java).first { it.name == name }
        return RtTyping.typeOfBinding(binding).render()
    }

    fun `test a written type`() {
        assertEquals(listOf("u8"), literals("fn f() { let a: u8 = 1; }"))
        assertEquals(listOf("f32"), literals("fn f() { let a: f32 = 1.5; }"))
        assertEquals(listOf("i64", "i64"), literals("fn f() { let a: i64 = -(1 + 2); }"))
        assertEquals(listOf("u16"), literals("const LIMIT: u16 = 500;"))
    }

    fun `test nothing asked leaves it open`() {
        assertEquals(listOf("{integer}"), literals("fn f() { let a = 1; }"))
        assertEquals(listOf("{float}"), literals("fn f() { let a: u8 = 1.5; }"))
        assertEquals(listOf("{integer}", "{integer}"), literals("fn f() { let a = 1 + 2; }"))
    }

    fun `test an argument and a field`() {
        assertEquals(listOf("u32", "i8"), literals("fn take(a: u32, b: i8) {}\nfn f() { take(1, 2); }"))
        assertEquals(listOf("{integer}"), literals("fn take<T>(a: T) {}\nfn f() { take(1); }"))
        assertEquals(listOf("u16"), literals("struct P { x: u16 }\nfn f() { let p = P { x: 1 }; }"))
        assertEquals(listOf("u64"), literals("struct M(u64);\nfn f() { let m = M(1); }"))
        assertEquals(
            listOf("u16", "u16"),
            literals("struct P { x: u16 }\nimpl P { fn scale(&self, by: u16) -> u16 { self.x * by } }\nfn f(p: P) { p.scale(2); P::scale(&p, 3); }"),
        )
    }

    fun `test what a function returns`() {
        assertEquals(listOf("u8"), literals("fn f() -> u8 { 1 }"))
        assertEquals(listOf("u8", "u8"), literals("fn f(a: bool) -> u8 { if a { return 1; } 2 }"))
        assertEquals(listOf("i16", "i16"), literals("fn f(a: bool) -> i16 { if a { 1 } else { 2 } }"))
        assertEquals(listOf("u8", "u8"), literals("fn f(a: u8) -> u8 { match a { 0 => 1, _ => 2 } }"))
    }

    fun `test the other side of an operator`() {
        assertEquals(listOf("u64"), literals("fn f(a: u64) -> bool { a < 10 }"))
        assertEquals(listOf("usize"), literals("fn f(a: usize) -> usize { a + 1 }"))
        assertEquals(listOf("u32"), literals("fn f(mut a: u32) { a += 1; }"))
        assertEquals(listOf("i32"), literals("fn f(mut a: i32) { a = 0; }"))
        assertEquals(listOf("{integer}"), literals("fn f(a: u64) -> u64 { a << 3 }"))
        assertEquals(listOf("usize"), literals("fn f(n: usize) { for i in 0..n {} }"))
    }

    fun `test an index and a count`() {
        assertEquals(listOf("usize", "usize"), literals("fn f(a: [u8; 4]) -> u8 { a[0] }"))
        assertEquals(listOf("usize", "u8", "usize"), literals("fn f() { let a: [u8; 4] = [0; 4]; }"))
    }

    fun `test a variable has the type that its use asks for`() {
        assertEquals("usize", variable("fn f(n: usize) { let mut it = 0; while it < n { it += 1; } }"))
        assertEquals("u8", variable("fn take(a: u8) {}\nfn f() { let it = 1; take(it); }"))
        assertEquals("u16", variable("fn f() -> u16 { let it = 1; it }"))
        assertEquals("{integer}", variable("fn f() { let it = 1; }"))
        assertEquals("f64", variable("fn f(a: f64) -> f64 { let it = 0.5; a * it }"))
    }
}
