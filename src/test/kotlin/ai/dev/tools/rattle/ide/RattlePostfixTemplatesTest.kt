package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.templates.RattleExpressionSelector
import ai.dev.tools.rattle.ide.templates.RattlePostfixTemplate
import ai.dev.tools.rattle.ide.templates.RattlePostfixTemplateProvider
import com.intellij.codeInsight.template.impl.TemplateManagerImpl
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Postfix templates of Rattle: an expression, a dot, a key and Tab. */
class RattlePostfixTemplatesTest : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
    }

    private fun expand(before: String, after: String) {
        myFixture.configureByText("lib.rt", before)
        myFixture.type("\t")
        assertEquals(after.replace("<caret>", ""), myFixture.editor.document.text)
        if ("<caret>" in after) myFixture.checkResult(after)
    }

    private fun stays(text: String) {
        myFixture.configureByText("lib.rt", text)
        myFixture.type("\t")
        val now = myFixture.editor.document.text
        assertTrue(now, now.replace("\t", "").replace(" ", "") == text.replace("<caret>", "").replace(" ", ""))
    }

    fun `test if`() = expand(
        "fn f() {\n    items.is_empty().if<caret>\n}",
        "fn f() {\n    if items.is_empty() {\n        <caret>\n    }\n}",
    )

    fun `test if takes the whole condition`() = expand(
        "fn f() {\n    a == b.if<caret>\n}",
        "fn f() {\n    if a == b {\n        \n    }\n}",
    )

    fun `test while`() = expand(
        "fn f() {\n    i < n.while<caret>\n}",
        "fn f() {\n    while i < n {\n        <caret>\n    }\n}",
    )

    fun `test match`() = expand(
        "fn f() {\n    self.kind.match<caret>\n}",
        "fn f() {\n    match self.kind {\n        <caret>\n    }\n}",
    )

    fun `test let`() {
        myFixture.configureByText("lib.rt", "fn f() {\n    read(a, b).let<caret>\n}")
        myFixture.type("\t")
        myFixture.type("line\t")
        myFixture.checkResult("fn f() {\n    let line = read(a, b);<caret>\n}")
    }

    fun `test let takes the whole value`() {
        myFixture.configureByText("lib.rt", "fn f() {\n    a + b.let<caret>\n}")
        myFixture.type("\t")
        myFixture.type("sum\t")
        myFixture.checkResult("fn f() {\n    let sum = a + b;<caret>\n}")
    }

    fun `test ret`() = expand(
        "fn f() -> u8 {\n    a.get().ret<caret>\n}",
        "fn f() -> u8 {\n    return a.get();<caret>\n}",
    )

    fun `test not`() = expand(
        "fn f() {\n    let a = b.is_empty().not<caret>;\n}",
        "fn f() {\n    let a = !b.is_empty()<caret>;\n}",
    )

    fun `test of several expressions the narrowest is the first choice`() = expand(
        "fn f() {\n    let a = b == c.not<caret>;\n}",
        "fn f() {\n    let a = b == !c<caret>;\n}",
    )

    fun `test not puts an operation into brackets`() {
        myFixture.configureByText("lib.rt", "fn f() {\n    let a = b == c<caret>;\n}")
        val offset = myFixture.caretOffset
        val context = myFixture.file.findElementAt(offset - 1)!!
        val expressions = RattleExpressionSelector(false).getExpressions(context, myFixture.editor.document, offset)
        assertEquals(listOf("c", "b == c"), expressions.map { it.text })
        val templates = RattlePostfixTemplateProvider().templates.associateBy { it.key }
        fun text(key: String, index: Int) = (templates[key] as RattlePostfixTemplate).getTemplateString(expressions[index])
        assertEquals("!\$expr\$\$END\$", text(".not", 0))
        assertEquals("!(\$expr\$)\$END\$", text(".not", 1))
        assertEquals("&(\$expr\$)\$END\$", text(".ref", 1))
        assertEquals("&mut (\$expr\$)\$END\$", text(".refm", 1))
        assertEquals("Some(\$expr\$)\$END\$", text(".some", 1))
        assertEquals("(\$expr\$)\$END\$", text(".par", 1))
    }

    fun `test not of an expression in brackets`() = expand(
        "fn f() {\n    let a = (b == c).not<caret>;\n}",
        "fn f() {\n    let a = !(b == c)<caret>;\n}",
    )

    fun `test ref`() = expand(
        "fn f() {\n    call(items.ref<caret>);\n}",
        "fn f() {\n    call(&items<caret>);\n}",
    )

    fun `test refm`() = expand(
        "fn f() {\n    call(items.refm<caret>);\n}",
        "fn f() {\n    call(&mut items<caret>);\n}",
    )

    fun `test par`() = expand(
        "fn f() {\n    let a = b.c().par<caret>;\n}",
        "fn f() {\n    let a = (b.c())<caret>;\n}",
    )

    fun `test some`() = expand(
        "fn f() -> Option<u8> {\n    a.get().some<caret>\n}",
        "fn f() -> Option<u8> {\n    Some(a.get())<caret>\n}",
    )

    fun `test ok`() = expand(
        "fn f() -> Result<u8, E> {\n    1.ok<caret>\n}",
        "fn f() -> Result<u8, E> {\n    Ok(1)<caret>\n}",
    )

    fun `test err`() = expand(
        "fn f() -> Result<u8, E> {\n    E::new(1).err<caret>\n}",
        "fn f() -> Result<u8, E> {\n    Err(E::new(1))<caret>\n}",
    )

    fun `test in an argument only the argument is taken`() = expand(
        "fn f() {\n    call(first, second.some<caret>);\n}",
        "fn f() {\n    call(first, Some(second)<caret>);\n}",
    )

    fun `test a key that is not a template stays`() = stays("fn f() {\n    a.zzz<caret>\n}")

    fun `test a key in a comment stays`() = stays("fn f() {\n    // a.if<caret>\n}")

    fun `test a key after no expression stays`() = stays("fn f() {\n    .if<caret>\n}")

    fun `test the expressions that end at an offset`() {
        myFixture.configureByText("lib.rt", "fn f() {\n    let a = b + c.d()<caret>;\n}")
        val offset = myFixture.caretOffset
        val context = myFixture.file.findElementAt(offset - 1)!!
        val all = RattleExpressionSelector(false).getExpressions(context, myFixture.editor.document, offset).map { it.text }
        assertEquals(listOf("c.d()", "b + c.d()"), all)
        val widest = RattleExpressionSelector(true).getExpressions(context, myFixture.editor.document, offset).map { it.text }
        assertEquals(listOf("b + c.d()"), widest)
        assertTrue(RattleExpressionSelector(true).hasExpression(context, myFixture.editor.document, offset))
        assertFalse(RattleExpressionSelector(true).hasExpression(context, myFixture.editor.document, offset - 1))
    }

    fun `test no expression in a type`() {
        myFixture.configureByText("lib.rt", "fn f(a: u8<caret>) {}")
        val offset = myFixture.caretOffset
        val context = myFixture.file.findElementAt(offset - 1)!!
        assertEquals(emptyList<String>(), RattleExpressionSelector(false).getExpressions(context, myFixture.editor.document, offset).map { it.text })
    }

    fun `test the provider's templates`() {
        val provider = RattlePostfixTemplateProvider()
        val keys = provider.templates.map { it.key }
        assertEquals(listOf(".if", ".while", ".match", ".let", ".ret", ".not", ".ref", ".refm", ".par", ".some", ".ok", ".err"), keys)
        for (template in provider.templates) {
            assertTrue(template.key, template.description.isNotBlank())
            assertTrue(template.key, template.example.contains("expr"))
        }
        assertTrue(provider.isTerminalSymbol('.'))
        assertFalse(provider.isTerminalSymbol('a'))
    }
}
