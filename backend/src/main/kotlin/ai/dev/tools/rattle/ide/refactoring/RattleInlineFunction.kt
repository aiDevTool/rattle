package ai.dev.tools.rattle.ide.refactoring

import ai.dev.tools.rattle.ide.intentions.Tree
import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtSelfParameter
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.resolve.RtModules
import com.intellij.codeInsight.TargetElementUtil
import com.intellij.lang.Language
import com.intellij.lang.refactoring.InlineActionHandler
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.util.CommonRefactoringUtil

/**
 * Puts a function's body where the function is called. At a call, only that call is replaced. At the
 * function's own name, every call is, and the function is removed.
 *
 * It refuses whatever could change what the code means: a contract that the callers would lose, an early
 * `return` or a `?`, a body whose names mean other things at the call, an argument that would be computed
 * at another time or more than once.
 */
class RattleInlineFunctionHandler : InlineActionHandler() {
    private val title = "Inline Function"

    override fun isEnabledForLanguage(language: Language): Boolean = language === RattleLanguage

    override fun canInlineElement(element: PsiElement): Boolean = element is RtFunction && element.block != null

    private class Refusal(message: String) : Exception(message)

    private fun refuse(message: String): Nothing = throw Refusal(message)

    /** A call, with what stands for `self` and for each parameter. */
    private class Call(val whole: PsiElement, val receiver: PsiElement?, val arguments: List<PsiElement>)

    override fun inlineElement(project: Project, editor: Editor?, element: PsiElement) {
        val function = element as RtFunction
        val file = function.containingFile
        try {
            val name = function.name ?: return
            checkFunction(function, name)
            val references = ReferencesSearch.search(function, function.useScope).findAll()
            val atCaret = editor?.let { TargetElementUtil.findReference(it, it.caretModel.offset) }?.element
            val only = references.map { it.element }.firstOrNull { it === atCaret }
            val uses = if (only != null) listOf(only) else references.map { it.element }
            if (uses.isEmpty()) refuse("'$name' is never called")
            val calls = uses.map { callOf(it, function, name) }
            for (call in calls) {
                if (call.whole.containingFile !== file) refuse("'$name' is called from another file, where the names of its body may mean other things")
                if (RtModules.containing(call.whole) !== RtModules.containing(function)) {
                    refuse("'$name' is called from another module, where the names of its body may mean other things")
                }
                if (PsiTreeUtil.isAncestor(function, call.whole, false)) refuse("'$name' calls itself")
            }
            for (first in calls) {
                for (second in calls) {
                    if (first !== second && PsiTreeUtil.isAncestor(first.whole, second.whole, true)) refuse("'$name' is called inside an argument of its own call")
                }
            }
            val edits = calls.map { it.whole.textRange to written(function, it) }.toMutableList()
            val calledRanges = edits.map { it.first }
            if (only == null) edits += lines(function) to ""
            if (!CommonRefactoringUtil.checkReadOnlyStatus(project, file)) return
            val document = PsiDocumentManager.getInstance(project).getDocument(file) ?: return
            WriteCommandAction.runWriteCommandAction(project, title, null, {
                Refactor.apply(document, edits)
                val documents = PsiDocumentManager.getInstance(project)
                documents.commitDocument(document)
                // Each new piece is indented as its place asks. A piece moves by what changed above it.
                val style = CodeStyleManager.getInstance(project)
                for (range in calledRanges.sortedByDescending { it.startOffset }) {
                    val moved = edits.filter { it.first.startOffset < range.startOffset }.sumOf { it.second.length - it.first.length }
                    val text = edits.first { it.first === range }.second
                    if ('\n' !in text) continue
                    val start = range.startOffset + moved
                    style.adjustLineIndent(file, TextRange(start, start + text.length))
                    documents.commitDocument(document)
                }
            }, file)
        } catch (refusal: Refusal) {
            if (editor != null) Refactor.fail(project, editor, title, refusal.message.orEmpty())
        }
    }

    private fun checkFunction(function: RtFunction, name: String) {
        val block = function.block ?: refuse("'$name' has no body")
        if (function.clauses.isNotEmpty()) refuse("'$name' has a contract, which its callers would lose")
        if (function.isUnsafe) refuse("'$name' is unsafe, and its body would need an 'unsafe' block at each call")
        if (function.isAsync) refuse("'$name' is async")
        if (function.isAsm) refuse("'$name' is machine code")
        if (function.isTest) refuse("'$name' is a test")
        if (function.typeParameterList != null) refuse("'$name' has generic parameters")
        val owner = function.owner
        if (owner is RtTraitItem || (owner is RtImplItem && owner.traitRef != null)) refuse("'$name' is a trait's method, which a call may reach through the trait")
        for (leaf in SyntaxTraverser.astTraverser(block.node).filter { it.firstChildNode == null }) {
            when (leaf.elementType) {
                RtTokens.RETURN -> refuse("'$name' has a 'return', which would leave the caller")
                RtTokens.QUESTION -> refuse("'$name' has a '?', which would leave the caller")
                RtTokens.SELF_TYPE -> refuse("'$name' names 'Self', which is another type at a call")
            }
        }
        if (PsiTreeUtil.findChildrenOfType(block, RtFunction::class.java).isNotEmpty()) refuse("'$name' declares a function in its body")
        for (parameter in function.valueParameters) {
            val pattern = parameter.pattern
            if (pattern !is RtBindingPat || pattern.node.getChildren(RtElementTypes.PATTERNS).isNotEmpty() || pattern.node.findChildByType(RtTokens.REF) != null) {
                refuse("A parameter of '$name' is a pattern, and no plain name")
            }
        }
        val loose = Refactor.looseNames(block)
        val parameters = function.valueParameters.mapNotNull { (it.pattern as? RtBindingPat)?.name }
        (parameters + listOfNotNull("self".takeIf { function.isMethod })).firstOrNull { it in loose }?.let {
            refuse("'$it' is used in a macro or in a text, which an argument can't be written into")
        }
    }

    private fun callOf(use: PsiElement, function: RtFunction, name: String): Call {
        if (use.node.elementType === RtElementTypes.METHOD_CALL_EXPR) {
            val receiver = Refactor.firstExpression(use) ?: refuse("A call of '$name' has no receiver")
            return Call(use, receiver, arguments(use).filter { it !== receiver })
        }
        val expression = (use as? RtPath)?.parent?.takeIf { it.node.elementType === RtElementTypes.PATH_EXPR }
        val call = expression?.parent?.takeIf { it.node.elementType === RtElementTypes.CALL_EXPR && Refactor.firstExpression(it) === expression }
            ?: refuse("'$name' is used as a value, imported or named in a clause, and not only called")
        if (Refactor.inMacroText(call)) refuse("'$name' is called in the text of a macro")
        val all = arguments(call)
        // `Type::method(value, ..)` gives `self` as the first argument.
        return if (function.isMethod) Call(call, all.firstOrNull() ?: refuse("A call of '$name' gives no 'self'"), all.drop(1)) else Call(call, null, all)
    }

    private fun arguments(call: PsiElement): List<PsiElement> {
        val list = call.node.findChildByType(RtElementTypes.VALUE_ARGUMENT_LIST)?.psi ?: return emptyList()
        return list.node.getChildren(RtElementTypes.EXPRESSIONS).map { it.psi }
    }

    /** A name, a number or a text, and a field of those: what costs nothing and changes nothing when it is read. */
    private fun isPlain(expression: PsiElement): Boolean = when (expression.node.elementType) {
        RtElementTypes.LITERAL_EXPR -> true
        RtElementTypes.PATH_EXPR -> true
        RtElementTypes.FIELD_EXPR -> Refactor.firstExpression(expression)?.let(::isPlain) == true
        RtElementTypes.REF_EXPR -> expression.node.findChildByType(RtTokens.MUT) == null && Refactor.firstExpression(expression)?.let(::isPlain) == true
        else -> false
    }

    /** The variables that the code declares: by `let`, a pattern or a closure's parameter. */
    private fun declared(code: PsiElement): Set<String> =
        PsiTreeUtil.findChildrenOfType(code, RtBindingPat::class.java).filter { it.isDeclaration }.mapNotNullTo(HashSet()) { it.name }

    private fun namesRead(expression: PsiElement): Set<String> =
        (PsiTreeUtil.findChildrenOfType(expression, RtPath::class.java) + listOfNotNull(expression as? RtPath))
            .filter { it.qualifier == null && it.parent !is RtPath }.mapNotNullTo(HashSet()) { it.referenceName } + Refactor.looseNames(expression)

    /** The body as it stands in place of the call. */
    private fun written(function: RtFunction, call: Call): String {
        val name = function.name.orEmpty()
        val block = function.block!!
        val parameters = function.valueParameters.map { it.pattern as RtBindingPat }
        if (parameters.size != call.arguments.size) refuse("A call of '$name' gives ${call.arguments.size} arguments, and it takes ${parameters.size}")
        val uses = Refactor.locals(block)
        val bodyNames = declared(block)
        val edits = ArrayList<Pair<TextRange, String>>()
        val lets = ArrayList<String>()
        val letNames = HashSet<String>()

        // `self`
        val self = function.selfParameter as? RtSelfParameter
        if (self != null) {
            val receiver = call.receiver!!
            val selfUses = uses.filter { it.target === self }
            if (selfUses.size > 1 && !isPlain(receiver)) refuse("The receiver '${receiver.text}' would be computed more than once")
            if (selfUses.isNotEmpty() && namesRead(receiver).any { it in bodyNames }) refuse("The receiver '${receiver.text}' names a variable that the body of '$name' declares too")
            for (use in selfUses) {
                val expression = use.path.parent
                val holder = expression.parent
                val isMember = holder != null && Refactor.firstExpression(holder) === expression &&
                    (holder.node.elementType === RtElementTypes.FIELD_EXPR || holder.node.elementType === RtElementTypes.METHOD_CALL_EXPR)
                // `*self` and `self` as a value are a reference in the body, and the receiver may be none.
                if (!isMember && self.isReference) refuse("'self' is used as a reference in '$name', which the receiver '${receiver.text}' may not be")
                edits += expression.textRange to if (Inlining.needsBrackets(receiver, expression)) "(${receiver.text})" else receiver.text
            }
        }

        // The parameters, in their order: an argument is computed once, before the body.
        for ((parameter, argument) in parameters.zip(call.arguments)) {
            val parameterName = parameter.name ?: continue
            val own = uses.filter { it.target === parameter }
            val read = namesRead(argument)
            read.firstOrNull { it in letNames }?.let {
                refuse("The argument '${argument.text}' names '$it', which is a parameter of '$name' too")
            }
            val isSame = argument.node.elementType === RtElementTypes.PATH_EXPR && argument.text == parameterName
            val direct = isSame || (isPlain(argument) && !parameter.isMutable && read.none { it in bodyNames })
            if (direct) {
                for (use in own) {
                    val expression = use.path.parent
                    edits += expression.textRange to if (Inlining.needsBrackets(argument, expression)) "(${argument.text})" else argument.text
                }
            } else {
                if (own.isEmpty() && isPlain(argument)) continue
                lets += "let ${if (parameter.isMutable) "mut " else ""}$parameterName = ${argument.text};"
                letNames += parameterName
            }
        }

        val statements = Tree.kids(block.node).filter { it.elementType !== RtTokens.LBRACE && it.elementType !== RtTokens.RBRACE }
        val base = block.textRange.startOffset
        val text = StringBuilder(block.text)
        for ((range, replacement) in edits.sortedByDescending { it.first.startOffset }) {
            text.replace(range.startOffset - base, range.endOffset - base, replacement)
        }
        val inside = text.substring(1, text.length - 1).trim()
        val single = statements.singleOrNull()
        val isValue = single != null && single.elementType === RtElementTypes.EXPR_STMT && !single.text.trimEnd().endsWith(";")
        if (lets.isEmpty() && isValue) {
            val value = Refactor.firstExpression(single!!.psi) ?: return inside
            val brackets = value.node.elementType !in Inlining.ATOMS && call.whole.parent?.node?.elementType !in Inlining.LISTS
            return if (brackets) "($inside)" else inside
        }
        if (lets.isEmpty() && statements.isEmpty()) return "()"
        return "{\n" + (lets + listOf(inside).filter { it.isNotEmpty() }).joinToString("\n") + "\n}"
    }

    /** The function with its lines, and the empty line after them. */
    private fun lines(function: RtFunction): TextRange {
        val chars = function.containingFile.text
        var start = function.textRange.startOffset
        var end = function.textRange.endOffset
        while (start > 0 && (chars[start - 1] == ' ' || chars[start - 1] == '\t')) start--
        while (end < chars.length && (chars[end] == ' ' || chars[end] == '\t')) end++
        if (end < chars.length && chars[end] == '\n') end++
        if ((start == 0 || chars[start - 1] == '\n') && end < chars.length && chars[end] == '\n') end++
        return TextRange(start, end)
    }
}
