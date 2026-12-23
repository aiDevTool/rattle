package ai.dev.tools.rattle.ide

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Join Lines in Rattle. */
class RattleJoinLinesTest : BasePlatformTestCase() {
    private fun join(before: String, after: String) {
        myFixture.configureByText("lib.rt", before)
        myFixture.performEditorAction(IdeActions.ACTION_EDITOR_JOIN_LINES)
        assertEquals(after.replace("<caret>", ""), myFixture.editor.document.text)
        if ("<caret>" in after) myFixture.checkResult(after)
    }

    fun `test two statements get a space`() = join(
        "fn f() {\n    a();<caret>\n    b();\n}",
        "fn f() {\n    a();<caret> b();\n}",
    )

    fun `test a link of a chain joins what it follows`() = join(
        "fn f() {\n    items<caret>\n        .iter();\n}",
        "fn f() {\n    items<caret>.iter();\n}",
    )

    fun `test a question mark joins what it follows`() = join(
        "fn f() {\n    read()<caret>\n        ?;\n}",
        "fn f() {\n    read()?;\n}",
    )

    fun `test an open bracket joins what it holds`() = join(
        "fn f() {\n    call(<caret>\n        first,\n    );\n}",
        "fn f() {\n    call(<caret>first,\n    );\n}",
    )

    fun `test a closing bracket takes the comma away`() = join(
        "fn f() {\n    call(first,<caret>\n    );\n}",
        "fn f() {\n    call(first<caret>);\n}",
    )

    fun `test a closing bracket without a comma`() = join(
        "fn f() {\n    call(first<caret>\n    );\n}",
        "fn f() {\n    call(first<caret>);\n}",
    )

    fun `test empty brackets`() = join("fn f() {\n    call(<caret>\n    );\n}", "fn f() {\n    call();\n}")

    fun `test square brackets`() = join(
        "const A: [u8; 2] = [<caret>\n    1,\n    2,\n];",
        "const A: [u8; 2] = [1,\n    2,\n];",
    )

    fun `test a closing square bracket takes the comma away`() = join(
        "const A: [u8; 2] = [1, 2,<caret>\n];",
        "const A: [u8; 2] = [1, 2];",
    )

    fun `test a closing brace of a literal takes the comma away`() = join(
        "fn f() -> Point {\n    Point { x: 1,<caret>\n    }\n}",
        "fn f() -> Point {\n    Point { x: 1<caret> }\n}",
    )

    fun `test an open brace gets a space`() = join(
        "fn f() -> Point {\n    Point {<caret>\n        x: 1 }\n}",
        "fn f() -> Point {\n    Point { x: 1 }\n}",
    )

    fun `test the arguments of several lines join one by one`() {
        myFixture.configureByText("lib.rt", "fn f() {\n    call(<caret>\n        first,\n        second,\n    );\n}")
        repeat(3) { myFixture.performEditorAction(IdeActions.ACTION_EDITOR_JOIN_LINES) }
        assertEquals("fn f() {\n    call(first, second);\n}", myFixture.editor.document.text)
    }

    fun `test a chain of several lines joins one by one`() {
        myFixture.configureByText("lib.rt", "fn f() {\n    items<caret>\n        .iter()\n        .rev()\n        .count();\n}")
        repeat(3) { myFixture.performEditorAction(IdeActions.ACTION_EDITOR_JOIN_LINES) }
        assertEquals("fn f() {\n    items.iter().rev().count();\n}", myFixture.editor.document.text)
    }

    fun `test selected lines join at once`() = join(
        "fn f() {\n    <selection>call(\n        first,\n        second,\n    );</selection>\n}",
        "fn f() {\n    call(first, second);\n}",
    )

    fun `test an operator that begins a line gets a space`() = join(
        "fn f() {\n    let a = b<caret>\n        + c;\n}",
        "fn f() {\n    let a = b + c;\n}",
    )

    // The formatter, and not the join, takes the space before a range's dots away.
    fun `test a range's dots are joined as the formatter writes them`() = join(
        "fn f() {\n    let a = b<caret>\n        ..c;\n}",
        "fn f() {\n    let a = b..c;\n}",
    )

    fun `test a dot in a comment is not a link`() = join(
        "fn f() {\n    a(); // one<caret>\n    // .two\n}",
        "fn f() {\n    a(); // one .two\n}",
    )

    fun `test line comments join into one`() = join(
        "// The first<caret>\n// and the second.\nfn f() {}",
        "// The first and the second.\nfn f() {}",
    )

    fun `test doc comments join into one`() = join(
        "/// The first<caret>\n/// and the second.\nfn f() {}",
        "/// The first and the second.\nfn f() {}",
    )

    fun `test inner doc comments join into one`() = join(
        "//! The first<caret>\n//!   and the second.\nfn f() {}",
        "//! The first and the second.\nfn f() {}",
    )

    fun `test a doc comment does not take a plain one in`() = join(
        "/// The first<caret>\n// and the second.\nfn f() {}",
        "/// The first and the second.\nfn f() {}",
    )

    fun `test a bracket in a text stays`() = join(
        "const A: &str = \"(<caret>\n    b\";",
        "const A: &str = \"( b\";",
    )

    fun `test a clause joins its function with a space`() = join(
        "fn f()<caret>\n    ensures { ⊤ }\n{\n}",
        "fn f() ensures { ⊤ }\n{\n}",
    )
}
