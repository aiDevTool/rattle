package ai.dev.tools.rattle.ide.refactoring

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.resolve.RtLexicalScope
import ai.dev.tools.rattle.resolve.RtNamespace
import ai.dev.tools.rattle.resolve.RtResolveContext
import com.intellij.lang.Language
import com.intellij.lang.refactoring.InlineActionHandler
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.refactoring.util.CommonRefactoringUtil

/** Puts the value of `let name = value;` where the name is used, and removes the declaration. */
class RattleInlineVariableHandler : InlineActionHandler() {
    private val title = RattleBundle.message("inline.inline.variable")

    override fun isEnabledForLanguage(language: Language): Boolean = language === RattleLanguage

    override fun canInlineElement(element: PsiElement): Boolean =
        element is RtBindingPat && element.isDeclaration && element.parent?.node?.elementType === RtElementTypes.LET_STMT

    override fun inlineElement(project: Project, editor: Editor?, element: PsiElement) {
        val variable = element as RtBindingPat
        val name = variable.name ?: return
        val let = variable.parent
        val file = let.containingFile
        fun fail(message: String) {
            if (editor != null) Refactor.fail(project, editor, title, message)
        }
        val value = Refactor.firstExpression(let) ?: return fail(RattleBundle.message("inline.is.declared.with.no.value", name))
        if (let.node.findChildByType(RtElementTypes.LET_ELSE) != null) return fail(RattleBundle.message("inline.is.declared.with.an.else", name))
        if (variable.node.findChildByType(RtTokens.REF) != null) return fail(RattleBundle.message("inline.borrows.its.value", name))
        val block = let.parent
        val scope = Refactor.functionOf(let) ?: block
        val uses = ReferencesSearch.search(variable, LocalSearchScope(scope)).findAll().map { it.element }
        if (uses.isEmpty()) return fail(RattleBundle.message("inline.is.never.used", name))
        val expressions = ArrayList<PsiElement>()
        for (use in uses) {
            val expression = (use as? RtPath)?.parent?.takeIf { it.node.elementType === RtElementTypes.PATH_EXPR }
                ?: return fail(RattleBundle.message("inline.is.used.in.a.clause.or.a", name))
            Refactor.refusal(expression)?.let { return fail(RattleBundle.message("inline.is.changed.after.it.is.declared", name)) }
            val parent = expression.parent
            if (parent?.node?.elementType === RtElementTypes.METHOD_CALL_EXPR && Refactor.firstExpression(parent) === expression && variable.isMutable) {
                return fail(RattleBundle.message("inline.is.declared.mut.and.a.method.may", name))
            }
            expressions += expression
        }
        // A name that only a macro's text or a quoted `{name}` holds has no path to rewrite.
        if (name in Refactor.looseNames(block, let.textRange.endOffset) && Refactor.variableNamed(block.lastChild, name) === variable) {
            return fail(RattleBundle.message("inline.may.be.used.in.a.macro.or", name))
        }
        // What the value names must mean the same where it goes.
        val context = RtResolveContext()
        for (read in Refactor.locals(value)) {
            val word = read.path.referenceName ?: continue
            for (expression in expressions) {
                val there = RtLexicalScope.resolve(expression, word, RtNamespace.VALUES_ONLY, context).firstOrNull()
                if (read.target is RtBindingPat && there !== read.target) {
                    return fail(RattleBundle.message("inline.the.value.uses.which.is.another.variable", word, name))
                }
            }
        }
        if (!CommonRefactoringUtil.checkReadOnlyStatus(project, file)) return
        val document = PsiDocumentManager.getInstance(project).getDocument(file) ?: return
        val text = value.text
        val edits = expressions.map { it.textRange to if (Inlining.needsBrackets(value, it)) "($text)" else text }.toMutableList()
        // The declaration goes with its line.
        val chars = document.charsSequence
        var start = let.textRange.startOffset
        var end = let.textRange.endOffset
        while (start > 0 && (chars[start - 1] == ' ' || chars[start - 1] == '\t')) start--
        while (end < chars.length && (chars[end] == ' ' || chars[end] == '\t')) end++
        val wholeLine = (start == 0 || chars[start - 1] == '\n') && end < chars.length && chars[end] == '\n'
        edits += if (wholeLine) TextRange(start, end + 1) to "" else let.textRange to ""
        WriteCommandAction.runWriteCommandAction(project, title, null, {
            Refactor.apply(document, edits)
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }, file)
    }
}

/** How a value is written where another expression stood. */
internal object Inlining {
    /** Whether the value has to stand in brackets where it goes, to be read as one. */
    fun needsBrackets(value: PsiElement, place: PsiElement): Boolean {
        val type = value.node.elementType
        if (type in ATOMS) return false
        val parent = place.parent ?: return false
        val holder = parent.node.elementType
        if (type === RtElementTypes.STRUCT_LITERAL) return holder in HEADS
        if (holder in LISTS) return false
        if (holder === RtElementTypes.INDEX_EXPR && Refactor.firstExpression(parent) !== place) return false
        if (Refactor.isAssignment(parent) && Refactor.firstExpression(parent) !== place) return false
        return true
    }

    val ATOMS = setOf(
        RtElementTypes.PATH_EXPR, RtElementTypes.CALL_EXPR, RtElementTypes.METHOD_CALL_EXPR, RtElementTypes.FIELD_EXPR,
        RtElementTypes.INDEX_EXPR, RtElementTypes.PAREN_EXPR, RtElementTypes.LITERAL_EXPR, RtElementTypes.MACRO_EXPR,
        RtElementTypes.TRY_EXPR, RtElementTypes.AWAIT_EXPR, RtElementTypes.TUPLE_EXPR, RtElementTypes.ARRAY_EXPR, RtElementTypes.UNIT_EXPR,
    )
    val HEADS = setOf(RtElementTypes.IF_EXPR, RtElementTypes.WHILE_EXPR, RtElementTypes.MATCH_EXPR, RtElementTypes.FOR_EXPR)
    val LISTS = setOf(
        RtElementTypes.LET_STMT, RtElementTypes.EXPR_STMT, RtElementTypes.VALUE_ARGUMENT_LIST, RtElementTypes.MACRO_ARGUMENTS,
        RtElementTypes.PAREN_EXPR, RtElementTypes.TUPLE_EXPR, RtElementTypes.ARRAY_EXPR, RtElementTypes.RETURN_EXPR,
        RtElementTypes.BREAK_EXPR, RtElementTypes.STRUCT_LITERAL_FIELD, RtElementTypes.MATCH_ARM, RtElementTypes.IF_EXPR,
        RtElementTypes.WHILE_EXPR, RtElementTypes.MATCH_EXPR,
    )
}
