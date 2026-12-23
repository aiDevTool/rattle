package ai.dev.tools.rattle.types

import ai.dev.tools.rattle.psi.RtBindingPat
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** How a clause sees a variable of each type that the language's reference speaks of. */
class RtClauseViewTest : BasePlatformTestCase() {
    private val types = "pub struct Vec<T> { first: T }\npub enum Option<T> { None, Some(T) }\npub struct Slot<T> { held: T }\npub struct Point { x: u8 }\npub struct Pair<A, B> { a: A, b: B }\n" +
        "pub struct Text { bytes: Vec<u8> }\nimpl Model for Text { ghost Value = { List ℕ }; }\n" +
        "pub struct Ring<T, N> { slots: Vec<T>, n: N }\nimpl<N, T> Model for Ring<T, N> {\n    ghost Value = { specs.ring.Ring T N };\n}\n"

    private fun seen(type: String, generics: String = ""): String? {
        myFixture.configureByText("lib.rt", types + "fn f$generics(it: $type) {}")
        val variable = PsiTreeUtil.findChildrenOfType(myFixture.file, RtBindingPat::class.java).first { it.name == "it" }
        return RtClauseView.ofVariable(RtTyping.typeOfBinding(variable)).render("it")
    }

    fun `test numbers`() {
        assertEquals("it : ℕ", seen("u8"))
        assertEquals("it : ℕ", seen("usize"))
        assertEquals("it : ℤ", seen("i64"))
        assertEquals("it : Bool", seen("bool"))
    }

    fun `test lists`() {
        assertEquals("it : List ℕ", seen("Vec<u32>"))
        assertEquals("it : List (List ℤ)", seen("Vec<Vec<i8>>"))
        assertEquals("it : List ℕ", seen("[u8; 4]"))
        assertEquals("it : List T", seen("Vec<T>", "<T>"))
    }

    fun `test options`() {
        assertEquals("it : Option ℕ", seen("Option<u8>"))
        assertEquals("it : Option (List ℕ)", seen("Slot<Vec<u8>>"))
    }

    fun `test references`() {
        assertEquals("it.now : ℕ", seen("&u8"))
        assertEquals("it.now : List ℕ", seen("&[u8]"))
        assertEquals("it.old, it.new : List ℕ", seen("&mut Vec<u8>"))
        assertEquals("it.old, it.new : List ℕ", seen("&mut [u8]"))
    }

    fun `test a pinned reference`() {
        assertEquals("it.reference.now : ℕ", seen("&pin const u8"))
        assertNull(seen("&pin mut u8"))
    }

    fun `test a type of the crate`() {
        assertEquals("it : types.Point", seen("Point"))
        assertEquals("it.now : types.Point", seen("&Point"))
        assertEquals("it.old, it.new : types.Point", seen("&mut Point"))
        assertEquals("it : List types.Point", seen("Vec<Point>"))
        assertEquals("it : types.Pair ℕ (List ℤ)", seen("Pair<u8, Vec<i8>>"))
    }

    fun `test a type in a module`() {
        myFixture.configureByText("lib.rt", "mod shapes { pub struct Round; }\nfn f(it: shapes::Round) {}")
        val variable = PsiTreeUtil.findChildrenOfType(myFixture.file, RtBindingPat::class.java).first { it.name == "it" }
        assertEquals("it : types.shapes-Round", RtClauseView.ofVariable(RtTyping.typeOfBinding(variable)).render("it"))
    }

    fun `test a type with a model`() {
        assertEquals("it : List ℕ", seen("Text"))
        assertEquals("it : specs.ring.Ring (List ℕ) ℤ", seen("Ring<Vec<u8>, i8>"))
        assertEquals("it.now : specs.ring.Ring T ℕ", seen("&Ring<T, char>", "<T>"))
    }

    fun `test scalars`() {
        assertEquals("it : ℕ", seen("char"))
        assertEquals("it : Float", seen("f64"))
        assertEquals("it : ⊤", seen("()"))
        assertEquals("it.now : List ℕ", seen("&str"))
    }

    fun `test tuples`() {
        assertEquals("it : ℕ × ℕ", seen("(u8, u8)"))
        assertEquals("it : ℕ × (List ℤ) × Bool", seen("(u8, Vec<i8>, bool)"))
        assertEquals("it : (ℕ × ℕ) × ℤ", seen("((u8, u8), i8)"))
        assertEquals("it : ℕ", seen("(u8,)"))
        assertEquals("it : List (ℕ × Bool)", seen("Vec<(u8, bool)>"))
        assertNull(seen("(u8, u8, u8, u8, u8, u8, u8, u8, u8, u8, u8, u8, u8)"))
    }

    fun `test nothing is said of the other types`() {
        assertNull(seen("*const u8"))
        assertNull(seen("fn(u8) -> u8"))
        assertNull(seen("Vec<*const u8>"))
    }
}
