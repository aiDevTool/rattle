package ai.dev.tools.rattle.ide.templates

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.codeInsight.template.Template
import com.intellij.codeInsight.template.postfix.templates.PostfixTemplate
import com.intellij.codeInsight.template.postfix.templates.PostfixTemplateExpressionSelector
import com.intellij.codeInsight.template.postfix.templates.PostfixTemplateProvider
import com.intellij.codeInsight.template.postfix.templates.StringBasedPostfixTemplate
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.TokenSet
import com.intellij.util.Function

/**
 * Postfix templates of Rattle: what is written after an expression and a dot, and Tab puts the expression
 * into it.
 *
 *     items.is_empty().if      if items.is_empty() {
 *                              }
 *     a == b.not               !(a == b)        or  a == !b, as chosen
 *     read().let               let x = read();
 */
class RattlePostfixTemplateProvider : PostfixTemplateProvider {
    private val templates: Set<PostfixTemplate> = linkedSetOf(
        RattlePostfixTemplate("if", "if expr { }", RattleBundle.message("postfix.templates.checks.the.expression"), "if \$expr\$ {\n    \$END\$\n}", Take.WHOLE, this),
        RattlePostfixTemplate("while", "while expr { }", RattleBundle.message("postfix.templates.loops.while.the.expression.holds"), "while \$expr\$ {\n    \$END\$\n}", Take.WHOLE, this),
        RattlePostfixTemplate("match", "match expr { }", RattleBundle.message("postfix.templates.matches.the.expression"), "match \$expr\$ {\n    \$END\$\n}", Take.WHOLE, this),
        RattlePostfixTemplate("let", "let x = expr;", RattleBundle.message("postfix.templates.names.the.expressions.value"), "let \$NAME\$ = \$expr\$;\$END\$", Take.WHOLE, this),
        RattlePostfixTemplate("ret", "return expr;", RattleBundle.message("postfix.templates.returns.the.expressions.value"), "return \$expr\$;\$END\$", Take.WHOLE, this),
        RattlePostfixTemplate("not", "!expr", RattleBundle.message("postfix.templates.negates.the.expression"), "!\$expr\$\$END\$", Take.OPERAND, this),
        RattlePostfixTemplate("ref", "&expr", RattleBundle.message("postfix.templates.borrows.the.expressions.value"), "&\$expr\$\$END\$", Take.OPERAND, this),
        RattlePostfixTemplate("refm", "&mut expr", RattleBundle.message("postfix.templates.borrows.the.expressions.value.to.change.it"), "&mut \$expr\$\$END\$", Take.OPERAND, this),
        RattlePostfixTemplate("par", "(expr)", RattleBundle.message("postfix.templates.puts.the.expression.into.brackets"), "(\$expr\$)\$END\$", Take.ANY, this),
        RattlePostfixTemplate("some", "Some(expr)", RattleBundle.message("postfix.templates.puts.the.expression.into.some"), "Some(\$expr\$)\$END\$", Take.ANY, this),
        RattlePostfixTemplate("ok", "Ok(expr)", RattleBundle.message("postfix.templates.puts.the.expression.into.ok"), "Ok(\$expr\$)\$END\$", Take.ANY, this),
        RattlePostfixTemplate("err", "Err(expr)", RattleBundle.message("postfix.templates.puts.the.expression.into.err"), "Err(\$expr\$)\$END\$", Take.ANY, this),
    )

    override fun getTemplates(): Set<PostfixTemplate> = templates

    override fun isTerminalSymbol(currentChar: Char): Boolean = currentChar == '.'

    override fun preExpand(file: PsiFile, editor: Editor) {}

    override fun afterExpand(file: PsiFile, editor: Editor) {}

    override fun preCheck(copyFile: PsiFile, realEditor: Editor, currentOffset: Int): PsiFile = copyFile
}

/** Which of the expressions that end at the dot a template takes. */
enum class Take {
    /** The widest one: a template that makes a statement of it. */
    WHOLE,

    /** Any of them, and one that has an operator of its own goes into brackets. */
    OPERAND,

    /** Any of them, as it is. */
    ANY,
}

class RattlePostfixTemplate(
    name: String,
    example: String,
    private val about: String,
    private val text: String,
    private val take: Take,
    provider: PostfixTemplateProvider,
) : StringBasedPostfixTemplate(name, example, RattleExpressionSelector(take == Take.WHOLE), provider) {
    override fun getDescription(): String = about

    override fun getTemplateString(element: PsiElement): String {
        val needsBrackets = take == Take.OPERAND && element.node.elementType in OPERATIONS
        return if (needsBrackets) text.replace("\$expr\$", "(\$expr\$)") else text
    }

    override fun setVariables(template: Template, element: PsiElement) {
        super.setVariables(template, element)
        if ("\$NAME\$" in text) template.addVariable("NAME", "", "\"x\"", true)
    }

    override fun getElementToRemove(expr: PsiElement): PsiElement = expr

    private companion object {
        val OPERATIONS = TokenSet.create(
            RtElementTypes.BINARY_EXPR, RtElementTypes.RANGE_EXPR, RtElementTypes.CAST_EXPR, RtElementTypes.LET_EXPR,
            RtElementTypes.LAMBDA_EXPR, RtElementTypes.RETURN_EXPR, RtElementTypes.BREAK_EXPR,
        )
    }
}

/** The expressions that end where the template's dot stood, from the narrowest to the widest. */
class RattleExpressionSelector(private val widestOnly: Boolean) : PostfixTemplateExpressionSelector {
    override fun hasExpression(context: PsiElement, copyDocument: Document, newOffset: Int): Boolean =
        getExpressions(context, copyDocument, newOffset).isNotEmpty()

    override fun getExpressions(context: PsiElement, document: Document, offset: Int): List<PsiElement> {
        if (context.containingFile !is RtFile) return emptyList()
        val found = ArrayList<PsiElement>()
        var node = context.node
        while (node != null && node.textRange.endOffset == offset) {
            if (node.elementType in RtElementTypes.EXPRESSIONS) {
                // Of two with the same text the wider one stands for both.
                if (found.isNotEmpty() && found.last().textRange == node.textRange) found.removeAt(found.size - 1)
                found.add(node.psi)
            }
            node = node.treeParent
        }
        return if (widestOnly && found.isNotEmpty()) listOf(found.last()) else found
    }

    override fun getRenderer(): Function<PsiElement, String> = Function { it.text }
}
