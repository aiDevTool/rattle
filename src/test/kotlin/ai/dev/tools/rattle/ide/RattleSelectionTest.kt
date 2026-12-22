package ai.dev.tools.rattle.ide

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Extend Selection in Rattle: the steps that the selection grows by. */
class RattleSelectionTest : BasePlatformTestCase() {
    /** Every selection from the caret up to the whole file. */
    private fun steps(text: String): List<String> {
        myFixture.configureByText("lib.rt", text)
        val steps = ArrayList<String>()
        repeat(40) {
            myFixture.performEditorAction(IdeActions.ACTION_EDITOR_SELECT_WORD_AT_CARET)
            val selected = myFixture.editor.selectionModel.selectedText ?: ""
            if (steps.lastOrNull() != selected) steps.add(selected)
        }
        return steps
    }

    /** The steps hold [expected] in this order; others may stand between them. */
    private fun grows(text: String, vararg expected: String) {
        val steps = steps(text)
        var from = 0
        for (step in expected) {
            val at = (from until steps.size).firstOrNull { steps[it] == step }
            assertNotNull("No step '$step' after step $from in:\n" + steps.joinToString("\n---\n"), at)
            from = at!! + 1
        }
    }

    fun `test arguments without their brackets`() = grows(
        "fn f() {\n    call(fi<caret>rst, second);\n}",
        "first", "first, second", "(first, second)", "call(first, second)",
    )

    fun `test a body without its braces`() = grows(
        "fn f() {\n    a<caret>();\n    b();\n}",
        "a", "a()", "a();", "    a();\n", "    a();\n    b();\n", "{\n    a();\n    b();\n}",
    )

    fun `test a statement with its whole line`() = grows(
        "fn f() {\n    let a<caret> = 1;\n    b();\n}",
        "a", "let a = 1;", "    let a = 1;\n",
    )

    fun `test a text without its quotes`() = grows(
        "const A: &str = \"one t<caret>wo\";",
        "two", "one two", "\"one two\"",
    )

    fun `test a raw text without its quotes`() = grows(
        "const A: &str = r#\"one t<caret>wo\"#;",
        "one two", "r#\"one two\"#",
    )

    fun `test parameters without their brackets`() = grows(
        "fn f(a<caret>: u8, b: u8) {}",
        "a", "a: u8", "a: u8, b: u8", "(a: u8, b: u8)",
    )

    fun `test type arguments without their brackets`() = grows(
        "fn f(a: Map<K<caret>ey, Value>) {}",
        "Key", "Key, Value", "<Key, Value>", "Map<Key, Value>",
    )

    fun `test fields without their braces`() = grows(
        "struct Point {\n    x<caret>: u8,\n    y: u8,\n}",
        "x", "x: u8", "    x: u8,\n", "    x: u8,\n    y: u8,\n", "{\n    x: u8,\n    y: u8,\n}",
    )

    fun `test arms without their braces`() = grows(
        "fn f(a: u8) -> u8 {\n    match a {\n        1<caret> => 2,\n        _ => 0,\n    }\n}",
        "1 => 2,", "        1 => 2,\n        _ => 0,\n", "    match a {\n        1 => 2,\n        _ => 0,\n    }\n",
    )

    fun `test an array without its brackets`() = grows(
        "const A: [u8; 2] = [1<caret>0, 20];",
        "10", "10, 20", "[10, 20]",
    )

    fun `test a clause's text without its braces`() = grows(
        "fn f(a: u8) -> u8\n    ensures { result ≡ a<caret>a }\n{\n    a\n}",
        "result ≡ aa", "{ result ≡ aa }", "ensures { result ≡ aa }",
    )

    fun `test brackets in a clause's text`() = grows(
        "fn f(a: u8) -> u8\n    ensures { result ≡ f (g a<caret>a b) c }\n{\n    a\n}",
        "g aa b", "(g aa b)", "result ≡ f (g aa b) c",
    )

    fun `test nested brackets in a clause's text`() = grows(
        "fn f(a: u8) -> u8\n    ensures { p [x, (y<caret>y, z)] }\n{\n    a\n}",
        "yy, z", "(yy, z)", "x, (yy, z)", "[x, (yy, z)]", "p [x, (yy, z)]",
    )

    fun `test brackets that do not hold the caret are not steps`() {
        val steps = steps("fn f(a: u8) -> u8\n    ensures { (a b) c<caret>c (d e) }\n{\n    a\n}")
        assertFalse(steps.toString(), "(a b)" in steps || "(d e)" in steps || "a b" in steps)
        assertTrue(steps.toString(), "(a b) cc (d e)" in steps)
    }

    fun `test a body on one line without its braces`() = grows(
        "fn f() { a<caret>(); b() }",
        "a()", "a(); b()", "{ a(); b() }",
    )

    fun `test a clause's text of several lines`() = grows(
        "fn f(a: u8) -> u8\n    ensures {\n        result ≡ a<caret>a\n          → ⊤\n    }\n{\n    a\n}",
        "aa", "result ≡ aa\n          → ⊤", "    ensures {\n        result ≡ aa\n          → ⊤\n    }\n",
    )

    fun `test the lines of one comment`() = grows(
        "// The first<caret> line\n// and the second.\n\n// Another.\nfn f() {}",
        "first", "// The first line", "// The first line\n// and the second.",
    )

    fun `test the lines of a doc comment`() = grows(
        "/// The first<caret> line\n/// and the second.\nfn f() {}",
        "/// The first line\n/// and the second.", "/// The first line\n/// and the second.\nfn f() {}",
    )

    fun `test a doc comment does not take a plain one in`() {
        val steps = steps("// Plain.\n/// The first<caret> line\n/// and the second.\nfn f() {}")
        assertTrue(steps.toString(), "/// The first line\n/// and the second." in steps)
        assertFalse(steps.toString(), "// Plain.\n/// The first line\n/// and the second." in steps)
    }

    fun `test a method with its whole lines`() = grows(
        "impl A {\n    fn first<caret>(&self) {}\n\n    fn second(&self) {}\n}",
        "first", "fn first(&self) {}", "    fn first(&self) {}\n", "    fn first(&self) {}\n\n    fn second(&self) {}\n",
    )

    fun `test empty brackets give no empty step`() {
        val steps = steps("fn f() {\n    call<caret>();\n}")
        assertFalse(steps.toString(), "" in steps.drop(1))
        assertTrue(steps.toString(), "call()" in steps)
    }

    fun `test it ends with the whole file`() {
        val text = "fn f() {\n    a();\n}\n"
        assertEquals(text, steps(text.replace("a()", "a<caret>()")).last())
    }
}
