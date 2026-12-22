package ai.dev.tools.rattle.types

import ai.dev.tools.rattle.psi.RtBindingPat
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** How a clause sees a variable of each type that the language's reference speaks of. */
class RtClauseViewTest : BasePlatformTestCase() {
    private val types = "pub struct Vec<T> { first: T }\npub enum Option<T> { None, Some(T) }\npub struct Slot<T> { held: T }\npub struct Point { x: u8 }\n"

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

    fun `test a reference to a type that the reference says nothing of`() {
        assertEquals("it.now", seen("&Point"))
        assertEquals("it.old, it.new", seen("&mut Point"))
    }

    fun `test nothing is said of the other types`() {
        assertNull(seen("Point"))
        assertNull(seen("char"))
        assertNull(seen("(u8, u8)"))
        assertNull(seen("Vec<Point>"))
        assertNull(seen("f64"))
    }
}
