package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.docs.RattleDocs
import ai.dev.tools.rattle.ide.docs.RattleDocumentationProvider
import ai.dev.tools.rattle.psi.RtNamedElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RattleDocumentationTest : BasePlatformTestCase() {
    private val provider = RattleDocumentationProvider()

    private fun named(text: String, name: String, index: Int = 0): RtNamedElement {
        myFixture.configureByText("lib.rt", text.trimIndent())
        return PsiTreeUtil.collectElementsOfType(myFixture.file, RtNamedElement::class.java).filter { it.name == name }[index]
    }

    private fun signature(text: String, name: String, index: Int = 0): String = RattleDocs.signature(named(text, name, index))

    private fun doc(text: String, name: String, index: Int = 0): String = provider.generateDoc(named(text, name, index), null)!!

    // Signatures

    fun `test a function's signature has no body`() =
        assertEquals("pub fn max<T: Ord>(x: T, y: T) -> T", signature("pub fn max<T: Ord>(x: T, y: T) -> T { x }", "max"))

    fun `test a function's signature has no clause`() = assertEquals(
        "fn max(x: u8, y: u8) -> u8",
        signature(
            """
            fn max(x: u8, y: u8) -> u8
                ensures { result ≥ x }
            { x }
            """,
            "max",
        ),
    )

    fun `test a signature on several lines is joined`() = assertEquals(
        "fn max( x: u8, y: u8, ) -> u8",
        signature("fn max(\n    x: u8,\n    y: u8,\n) -> u8 { x }", "max"),
    )

    fun `test a signature has no attribute`() =
        assertEquals("fn f()", signature("#[total]\n#[inline]\nfn f() {}", "f"))

    fun `test a trait's method without a body`() =
        assertEquals("fn area(&self) -> u8", signature("trait Area { fn area(&self) -> u8; }", "area"))

    fun `test a struct`() {
        assertEquals("pub struct Point<T>", signature("pub struct Point<T> { x: T }", "Point"))
        assertEquals("struct Unit", signature("struct Unit;", "Unit"))
    }

    fun `test an enum and its variant`() {
        val text = "enum Shape { Dot, Rect { w: u8 }, Pair(u8, u8) }"
        assertEquals("enum Shape", signature(text, "Shape"))
        assertEquals("Shape::Dot", signature(text, "Dot"))
        assertEquals("Shape::Rect { w: u8 }", signature(text, "Rect"))
        assertEquals("Shape::Pair(u8, u8)", signature(text, "Pair"))
    }

    fun `test a trait and a module`() {
        assertEquals("pub trait Area: Sized", signature("pub trait Area: Sized { fn f(); }", "Area"))
        assertEquals("mod inner", signature("mod inner { fn f() {} }", "inner"))
        assertEquals("pub mod outer", signature("pub mod outer;", "outer"))
    }

    fun `test a constant, a static and an alias`() {
        assertEquals("const LIMIT: u8 = 9", signature("const LIMIT: u8 = 9;", "LIMIT"))
        assertEquals("static COUNT: u8 = 0", signature("static COUNT: u8 = 0;", "COUNT"))
        assertEquals("type Pair = (u8, u8)", signature("type Pair = (u8, u8);", "Pair"))
    }

    fun `test a field`() = assertEquals("pub x: u8", signature("struct Point { pub x: u8 }", "x"))

    fun `test a macro`() = assertEquals("macro_rules! square", signature("macro_rules! square { () => {}; }", "square"))

    fun `test a parameter and a variable`() {
        val text = """
            struct Point { x: u8 }
            fn f(count: u8) {
                let total: u16 = 1;
                let p = Point { x: 1 };
                let unknown = make();
            }
        """
        assertEquals("count: u8", signature(text, "count"))
        assertEquals("let total: u16", signature(text, "total"))
        assertEquals("let p: Point", signature(text, "p"))
        assertEquals("let unknown", signature(text, "unknown"))
    }

    // Doc comments

    fun `test the lines of a doc comment`() {
        val element = named(
            """
            /// The larger of two.
            ///
            /// Ties go to `x`.
            fn max(x: u8, y: u8) -> u8 { x }
            """,
            "max",
        )
        assertEquals("The larger of two.\n\nTies go to `x`.", RattleDocs.docText(element))
    }

    fun `test a plain comment is no doc`() {
        assertEquals("", RattleDocs.docText(named("// only a note\nfn f() {}", "f")))
        assertEquals("", RattleDocs.docText(named("fn f() {}", "f")))
    }

    fun `test the doc of another item is not taken`() =
        assertEquals("", RattleDocs.docText(named("/// About g.\nfn g() {}\nfn f() {}", "f")))

    fun `test a block doc comment`() =
        assertEquals("About f.\nMore.", RattleDocs.docText(named("/**\n * About f.\n * More.\n */\nfn f() {}", "f")))

    fun `test a member's doc comment`() = assertEquals(
        "Its area.",
        RattleDocs.docText(named("trait Area {\n    /// Its area.\n    fn area(&self) -> u8;\n}", "area")),
    )

    fun `test a field's and a variant's doc comments`() {
        assertEquals("Across.", RattleDocs.docText(named("struct Point {\n    /// Across.\n    x: u8,\n}", "x")))
        assertEquals("Lit.", RattleDocs.docText(named("enum Light {\n    /// Lit.\n    On,\n}", "On")))
    }

    fun `test a file's inner doc`() {
        myFixture.configureByText("lib.rt", "//! Shapes.\n//! And more.\n\nfn f() {}")
        assertEquals("Shapes.\nAnd more.", RattleDocs.innerDocText(myFixture.file))
        val html = provider.generateDoc(myFixture.file, null)!!
        assertTrue(html, "<p>Shapes. And more.</p>" in html)
    }

    // Markdown

    fun `test paragraphs`() = assertEquals("<p>One two.</p><p>Three.</p>", RattleDocs.markdown("One\ntwo.\n\nThree."))

    fun `test code and bold`() =
        assertEquals("<p>Use <code>a &lt; b</code>, <b>always</b>.</p>", RattleDocs.markdown("Use `a < b`, **always**."))

    fun `test a fenced block keeps its lines`() = assertEquals(
        "<p>So:</p><pre>let a = 1;\n    b &amp; c</pre><p>End.</p>",
        RattleDocs.markdown("So:\n```rattle\nlet a = 1;\n    b & c\n```\nEnd."),
    )

    fun `test a heading and a list`() = assertEquals(
        "<p><b>Panics</b></p><ul><li>when empty</li><li>when <code>n</code> is 0</li></ul><p>Else fine.</p>",
        RattleDocs.markdown("# Panics\n- when empty\n- when `n` is 0\nElse fine."),
    )

    fun `test a link keeps its text`() = assertEquals("<p>See the book.</p>", RattleDocs.markdown("See [the book](https://example.org)."))

    fun `test html of a comment is escaped`() = assertEquals("<p>&lt;b&gt;no&lt;/b&gt;</p>", RattleDocs.markdown("<b>no</b>"))

    fun `test nothing of nothing`() = assertEquals("", RattleDocs.markdown("  \n"))

    // The whole

    fun `test a function's documentation`() {
        val html = doc(
            """
            /// The larger of two.
            #[total]
            fn max(x: u8, y: u8) -> u8
                requires { x ≠ y }
                ensures { result ≥ x }
            { x }
            """,
            "max",
        )
        assertTrue(html, "<code>fn max(x: u8, y: u8) -&gt; u8</code>" in html)
        assertTrue(html, "<p>The larger of two.</p>" in html)
        assertTrue(html, "Contract:" in html)
        assertTrue(html, "<pre>requires { x ≠ y }</pre>" in html)
        assertTrue(html, "<pre>ensures { result ≥ x }</pre>" in html)
        assertTrue(html, "Marks:" in html)
        assertTrue(html, "<code>#[total]</code> — it doesn't panic, and it ends" in html)
    }

    fun `test no section without a contract`() {
        val html = doc("#[inline]\nfn f() {}", "f")
        assertFalse(html, "Contract:" in html)
        assertFalse(html, "Marks:" in html)
        assertFalse(html, "class='content'" in html)
    }

    fun `test a member says where it is`() {
        val text = """
            struct Stack;
            trait Sized2 { fn size(&self) -> u8; }
            impl Stack { fn len(&self) -> u8 { 0 } }
            impl Sized2 for Stack { fn size(&self) -> u8 { 0 } }
        """
        assertTrue("trait Sized2" in doc(text, "size", 0))
        assertTrue("impl Stack" in doc(text, "len"))
        assertTrue("impl Sized2 for Stack" in doc(text, "size", 1))
    }

    fun `test a field and a variant say where they are`() {
        assertTrue("struct Point" in doc("struct Point { x: u8 }", "x"))
        assertTrue("enum Light" in doc("enum Light { On }", "On"))
    }

    fun `test the module's path`() {
        myFixture.addFileToProject("shapes/BUILD.bazel", "rattle_library(name = \"shapes\")")
        myFixture.addFileToProject("shapes/src/lib.rt", "pub mod round;")
        val file = myFixture.addFileToProject("shapes/src/round.rt", "/// A circle.\npub struct Circle { r: u8 }")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val circle = PsiTreeUtil.collectElementsOfType(myFixture.file, RtNamedElement::class.java).first { it.name == "Circle" }
        val html = provider.generateDoc(circle, null)!!
        assertTrue(html, "shapes::round" in html)
        assertTrue(html, "<p>A circle.</p>" in html)
        assertTrue(provider.generateDoc(myFixture.file, null)!!.contains("<code>shapes::round</code>"))
    }

    fun `test a module's inner doc`() {
        val html = doc("mod inner {\n    //! What is inside.\n    fn f() {}\n}", "inner")
        assertTrue(html, "<p>What is inside.</p>" in html)
    }

    fun `test a variable has no place`() {
        val html = doc("fn f(count: u8) {}", "count")
        assertTrue(html, "<code>count: u8</code>" in html)
        assertFalse(html, "grayed" in html)
    }

    // Through the editor

    fun `test the documentation at a usage`() {
        myFixture.configureByText(
            "lib.rt",
            """
            /// Adds one.
            fn next(n: u8) -> u8 { n + 1 }
            fn f() { ne<caret>xt(1); }
            """.trimIndent(),
        )
        val target = myFixture.elementAtCaret
        val html = provider.generateDoc(target, myFixture.file.findElementAt(myFixture.caretOffset))!!
        assertTrue(html, "<code>fn next(n: u8) -&gt; u8</code>" in html)
        assertTrue(html, "<p>Adds one.</p>" in html)
    }

    fun `test the hint of ctrl and hover`() {
        val element = named("fn max<T>(x: T, y: T) -> T { x }", "max")
        assertEquals("fn max&lt;T&gt;(x: T, y: T) -&gt; T", provider.getQuickNavigateInfo(element, null))
    }

    // What a clause sees

    fun `test a parameter's view in a clause`() {
        val code = "pub struct Vec<T> { first: T }\nfn push(count: u8, items: &mut Vec<i64>, seen: &[bool], other: *const u8) {}"
        assertTrue(doc(code, "count"), "In a clause:" in doc(code, "count") && "<code>count : ℕ</code>" in doc(code, "count"))
        assertTrue(doc(code, "items"), "<code>items.old, items.new : List ℤ</code>" in doc(code, "items"))
        assertTrue(doc(code, "seen"), "<code>seen.now : List Bool</code>" in doc(code, "seen"))
        assertFalse(doc(code, "other"), "In a clause:" in doc(code, "other"))
    }
}
