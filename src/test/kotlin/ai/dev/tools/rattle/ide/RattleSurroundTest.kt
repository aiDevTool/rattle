package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.editing.RattleExpressionSurroundDescriptor
import ai.dev.tools.rattle.ide.editing.RattleStatementsSurroundDescriptor
import com.intellij.codeInsight.generation.surroundWith.SurroundWithHandler
import com.intellij.lang.surroundWith.SurroundDescriptor
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Surround With in Rattle. */
class RattleSurroundTest : BasePlatformTestCase() {
    private val statements = RattleStatementsSurroundDescriptor()
    private val expressions = RattleExpressionSurroundDescriptor()

    private fun surround(descriptor: SurroundDescriptor, name: String, before: String, after: String) {
        myFixture.configureByText("lib.rt", before)
        val surrounder = descriptor.surrounders.single { it.templateDescription == name }
        val selection = myFixture.editor.selectionModel
        val elements = descriptor.getElementsToSurround(myFixture.file, selection.selectionStart, selection.selectionEnd)
        assertTrue("Nothing to surround", elements.isNotEmpty())
        assertTrue("Not applicable", surrounder.isApplicable(elements))
        SurroundWithHandler.invoke(project, myFixture.editor, myFixture.file, surrounder)
        myFixture.checkResult(after)
    }

    private fun none(descriptor: SurroundDescriptor, text: String) {
        myFixture.configureByText("lib.rt", text)
        val selection = myFixture.editor.selectionModel
        val elements = descriptor.getElementsToSurround(myFixture.file, selection.selectionStart, selection.selectionEnd)
        assertTrue(elements.joinToString { it.text }, elements.isEmpty())
    }

    fun `test statements go into an if`() = surround(
        statements, "if { }",
        "fn f() {\n    <selection>a();\n    b();</selection>\n    c();\n}",
        "fn f() {\n    if <caret> {\n        a();\n        b();\n    }\n    c();\n}",
    )

    fun `test a statement goes into a while`() = surround(
        statements, "while { }",
        "fn f() {\n    <selection>a();</selection>\n}",
        "fn f() {\n    while <caret> {\n        a();\n    }\n}",
    )

    fun `test statements go into a loop`() = surround(
        statements, "loop { }",
        "fn f() {\n    <selection>a();\n    b();</selection>\n}",
        "fn f() {\n    loop {\n        a();\n        b();\n    }<caret>\n}",
    )

    fun `test a statement goes into unsafe`() = surround(
        statements, "unsafe { }",
        "fn f() {\n    <selection>a();</selection>\n}",
        "fn f() {\n    unsafe {\n        a();\n    }<caret>\n}",
    )

    fun `test statements go into a block`() = surround(
        statements, "{ }",
        "fn f() {\n    <selection>let a = 1;\n    b(a);</selection>\n}",
        "fn f() {\n    {\n        let a = 1;\n        b(a);\n    }<caret>\n}",
    )

    fun `test the spaces around a selection do not count`() = surround(
        statements, "{ }",
        "fn f() {\n<selection>    a();\n</selection>}",
        "fn f() {\n    {\n        a();\n    }<caret>\n}",
    )

    fun `test a statement of several lines keeps its shape`() = surround(
        statements, "if { }",
        "fn f() {\n    <selection>call(\n        first,\n    );</selection>\n}",
        "fn f() {\n    if <caret> {\n        call(\n            first,\n        );\n    }\n}",
    )

    fun `test nested statements go into a nested if`() = surround(
        statements, "if { }",
        "fn f() {\n    loop {\n        <selection>a();</selection>\n    }\n}",
        "fn f() {\n    loop {\n        if <caret> {\n            a();\n        }\n    }\n}",
    )

    fun `test a part of a statement is not statements`() = none(
        statements, "fn f() {\n    let a = <selection>b + c</selection>;\n}",
    )

    fun `test halves of two statements are not statements`() = none(
        statements, "fn f() {\n    a(<selection>);\n    b(</selection>);\n}",
    )

    fun `test items outside a body are not statements`() = none(
        statements, "<selection>fn f() {}</selection>\n",
    )

    fun `test an empty selection gives nothing`() {
        none(statements, "fn f() {\n    <selection>  </selection>a();\n}")
        none(expressions, "fn f() {\n    <selection>  </selection>a();\n}")
    }

    fun `test an expression goes into brackets`() = surround(
        expressions, "(expr)",
        "fn f() {\n    let a = <selection>b * c</selection> + d;\n}",
        "fn f() {\n    let a = (b * c)<caret> + d;\n}",
    )

    fun `test an expression is negated`() = surround(
        expressions, "!(expr)",
        "fn f() {\n    if <selection>a == b</selection> {}\n}",
        "fn f() {\n    if !(a == b)<caret> {}\n}",
    )

    fun `test an expression goes into Some`() = surround(
        expressions, "Some(expr)",
        "fn f() -> Option<u8> {\n    <selection>a.get()</selection>\n}",
        "fn f() -> Option<u8> {\n    Some(a.get())<caret>\n}",
    )

    fun `test an expression goes into Ok`() = surround(
        expressions, "Ok(expr)",
        "fn f() -> Result<u8, E> {\n    <selection>1</selection>\n}",
        "fn f() -> Result<u8, E> {\n    Ok(1)<caret>\n}",
    )

    fun `test an expression goes into Err`() = surround(
        expressions, "Err(expr)",
        "fn f() -> Result<u8, E> {\n    <selection>E::new()</selection>\n}",
        "fn f() -> Result<u8, E> {\n    Err(E::new())<caret>\n}",
    )

    fun `test a part of a name is not an expression`() = none(
        expressions, "fn f() {\n    let a = <selection>bb</selection>b + c;\n}",
    )

    fun `test two halves are not an expression`() = none(
        expressions, "fn f() {\n    let a = b <selection>+ c * d</selection>;\n}",
    )

    fun `test a type is not an expression`() = none(
        expressions, "fn f(a: <selection>u8</selection>) {}",
    )

    fun `test the widest expression of a range is taken`() = surround(
        expressions, "(expr)",
        "fn f() {\n    let a = <selection>b.c()</selection>;\n}",
        "fn f() {\n    let a = (b.c())<caret>;\n}",
    )

    fun `test the descriptors are named for the list`() {
        assertEquals(listOf("if { }", "while { }", "loop { }", "unsafe { }", "{ }"), statements.surrounders.map { it.templateDescription })
        assertEquals(
            listOf("(expr)", "!(expr)", "Some(expr)", "Ok(expr)", "Err(expr)"),
            expressions.surrounders.map { it.templateDescription },
        )
        assertFalse(statements.isExclusive)
    }
}
