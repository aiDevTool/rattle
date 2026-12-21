package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.navigation.RattleBreadcrumbsProvider
import ai.dev.tools.rattle.ide.structure.RattleStructureElement
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.codeInsight.highlighting.BraceMatchingUtil
import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.psi.PsiElement
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RattleEditorTest : BasePlatformTestCase() {
    private fun structure(text: String): String {
        val file = myFixture.configureByText("lib.rt", text) as RtFile
        val lines = ArrayList<String>()
        fun walk(element: TreeElement, depth: Int) {
            if (depth >= 0) lines += "  ".repeat(depth) + element.presentation.presentableText
            element.children.forEach { walk(it, depth + 1) }
        }
        walk(RattleStructureElement(file), -1)
        return lines.joinToString("\n")
    }

    fun `test the structure view`() {
        val found = structure(
            """
            use std::marker::Model;
            ghost { from x use y };
            const LIMIT: usize = 8;
            static COUNT: u8 = 0;
            type Bytes = Vec<u8>;
            pub struct Even { n: u8, pin f: F, ghost even: { n % 2 ≡ 0 } }
            struct Pair(u8, u8);
            enum Shape { Dot, Circle(f64) }
            trait Score { ghost value: { Self → ℕ }; fn score(&self) -> u8; }
            impl Score for Even { ghost value = { λ it. it.n }; fn score(&self) -> u8 { self.n } }
            impl Ord for Point as ByX {}
            impl<T> Stack<T> { pub fn new() -> Stack<T> { todo!() } }
            mod inner { fn helper(a: u8,
                                  b: u8) {} }
            mod outer;
            macro_rules! m { () => {} }
            m! {}
            extern "C" { fn puts(text: *const u8) -> i32; }
            fn main() {}
            """.trimIndent(),
        )
        assertEquals(
            """
            LIMIT
            COUNT
            Bytes
            Even
              n: u8
              f: F
              ghost even
            Pair
            Shape
              Dot
              Circle
            Score
              ghost value
              score(&self) -> u8
            impl Score for Even
              ghost value
              score(&self) -> u8
            impl Ord for Point as ByX
            impl Stack<T>
              new() -> Stack<T>
            inner
              helper(a: u8, b: u8)
            outer
            m!
            extern "C"
              puts(text: *const u8) -> i32
            main()
            """.trimIndent(),
            found,
        )
    }

    fun `test folding`() {
        myFixture.configureByText(
            "lib.rt",
            """
            use a::b;
            use c::{
                d,
                e,
            };

            /// One.
            /// Two.
            fn f(x: u8) -> u8
                requires {
                    x < 9
                }
            {
                match x {
                    0 => 1,
                    _ => { x }
                }
            }

            /* a
               comment */
            struct S {
                a: u8,
            }
            fn one_line() { 1 }
            """.trimIndent(),
        )
        val folds = com.intellij.codeInsight.folding.CodeFoldingManager.getInstance(project)
            .apply { updateFoldRegions(myFixture.editor) }
            .let { myFixture.editor.foldingModel.allFoldRegions }
            .map { "${it.placeholderText} <- ${it.document.getText(it.textRange).lines().first().trim()}" }
        assertEquals(
            listOf(
                "... <- a::b;",
                "{...} <- {",
                "/// ... <- /// One.",
                "{ … } <- {",
                "{...} <- {",
                "{...} <- {",
                "/* ... */ <- /* a",
                "{...} <- {",
            ),
            folds,
        )
    }

    fun `test a line comment`() {
        myFixture.configureByText("lib.rt", "fn main() {\n    <caret>let x = 1;\n}")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        assertEquals("fn main() {\n    // let x = 1;\n}", myFixture.editor.document.text)
        myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.indexOf("let"))
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        assertEquals("fn main() {\n    let x = 1;\n}", myFixture.editor.document.text)
    }

    fun `test a block comment`() {
        myFixture.configureByText("lib.rt", "fn main() { <selection>let x = 1;</selection> }")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_BLOCK)
        assertEquals("fn main() { /*let x = 1;*/ }", myFixture.editor.document.text)
    }

    fun `test an antt line comment`() {
        myFixture.configureByText("Lib.antt", "<caret>abbrev pub larger : ℕ")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        assertEquals("-- abbrev pub larger : ℕ", myFixture.editor.document.text)
    }

    fun `test typing a brace or a quote gives its pair`() {
        myFixture.configureByText("lib.rt", "fn main() <caret>")
        myFixture.type("{")
        myFixture.checkResult("fn main() {<caret>}")
        myFixture.configureByText("lib.rt", "fn main() { f<caret> }")
        myFixture.type("(")
        myFixture.type("\"")
        myFixture.checkResult("fn main() { f(\"<caret>\") }")
    }

    fun `test a lifetime's quote gets no pair`() {
        myFixture.configureByText("lib.rt", "fn f<<caret>>() {}")
        myFixture.type("'")
        myFixture.checkResult("fn f<'<caret>>() {}")
    }

    private fun matchingBrace(text: String): Int {
        myFixture.configureByText("lib.rt", text)
        val offset = myFixture.caretOffset
        return BraceMatchingUtil.getMatchedBraceOffset(myFixture.editor, true, myFixture.file).also {
            assertTrue(it != offset)
        }
    }

    fun `test braces match across antt text`() {
        val text = "fn f() ensures <caret>{ a {x} \"}\" } { 1 }"
        val expected = text.replace("<caret>", "").indexOf(" { 1 }") - 1
        assertEquals(expected, matchingBrace(text))
    }

    fun `test breadcrumbs`() {
        myFixture.configureByText("lib.rt", "mod tests { impl<T> Stack<T> { fn pop(&mut self) { let x = <caret>1; } } }")
        val provider = RattleBreadcrumbsProvider()
        val crumbs = generateSequence(myFixture.file.findElementAt(myFixture.caretOffset) as PsiElement?) { it.parent }
            .filter { provider.acceptElement(it) }
            .map { provider.getElementInfo(it) }
            .toList().reversed()
        assertEquals(listOf("tests", "impl Stack<T>", "pop()"), crumbs)
    }
}
