package ai.dev.tools.rattle.ide.refactoring

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.ide.intentions.Tree
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtAttribute
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtLabelDecl
import ai.dev.tools.rattle.psi.RtMeta
import ai.dev.tools.rattle.psi.RtSelfParameter
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.types.RtTy
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.InputValidator
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.RefactoringActionHandler
import com.intellij.refactoring.util.CommonRefactoringUtil

/**
 * Makes a function of the selected expression or statements. The variables that the code reads become its
 * parameters, and those that it declares for the code after it are what it returns.
 *
 * Rattle's values are linear, so how a variable is passed matters. One that the later code still needs is
 * lent, as `&x` or `&mut x`, which the selected code must allow as it is written: it may read a field,
 * call a method that borrows, or lend the variable on. Where it does more, the refactoring says so and
 * changes nothing, as it does for code that returns, leaves a loop outside it, awaits or uses `?`.
 */
class RattleExtractFunctionHandler : RefactoringActionHandler {
    private val title = RattleBundle.message("extract.function.extract.function")

    private class Refused(message: String) : Exception(message)

    private fun refuse(message: String): Nothing = throw Refused(message)

    /** How a variable goes into the function. */
    private class Input(val name: String, val parameter: String, val argument: String, val rewrites: List<Pair<TextRange, String>>)

    private class Plan(
        val range: TextRange,
        val function: RtFunction,
        /** What the new function is written after. */
        val anchor: PsiElement,
        val inputs: List<Input>,
        /** `self`, `&self` or `&mut self` if the code is a method's, and `""` if it only names `Self`. */
        val receiver: String?,
        val result: String?,
        /** What the function ends with, to give back the variables that it declares. */
        val returned: String?,
        /** The pattern that takes those at the call. */
        val pattern: String?,
        val isExpression: Boolean,
        val endsWithValue: Boolean,
    )

    override fun invoke(project: Project, elements: Array<out PsiElement>, dataContext: DataContext?) {}

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?, dataContext: DataContext?) {
        if (editor == null || file !is RtFile) return
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        if (!editor.selectionModel.hasSelection()) return Refactor.fail(project, editor, title, RattleBundle.message("extract.function.select.the.expression.or.the.statements.to"))
        val plan = try {
            plan(file, editor)
        } catch (refused: Refused) {
            return Refactor.fail(project, editor, title, refused.message.orEmpty())
        }
        if (!CommonRefactoringUtil.checkReadOnlyStatus(project, file)) return
        val taken = Refactor.identifiers(file)
        val name = Refactor.nameInTests ?: if (Refactor.isTest) {
            Refactor.unique("extracted", taken)
        } else {
            Messages.showInputDialog(project, RattleBundle.message("extract.function.name.of.the.function"), title, null, Refactor.unique("extracted", taken), NameValidator(taken))
                ?: return
        }
        perform(project, editor, file, plan, name)
    }

    private class NameValidator(private val taken: Set<String>) : InputValidator {
        private val shape = Regex("[a-z_][a-z_0-9]*")

        override fun checkInput(input: String): Boolean = shape.matches(input) && input !in taken

        override fun canClose(input: String): Boolean = checkInput(input)
    }

    // What is selected

    /** The selected expression, or the selected statements of one block. */
    private fun selected(file: RtFile, editor: Editor): Pair<List<PsiElement>, Boolean> {
        Refactor.expressions(file, editor).singleOrNull()?.let { expression ->
            Refactor.refusal(expression)?.let(::refuse)
            return listOf(expression) to true
        }
        val (start, end) = Refactor.trimmed(editor.document, editor.selectionModel.selectionStart, editor.selectionModel.selectionEnd)
        if (start >= end) refuse(RattleBundle.message("extract.function.nothing.is.selected"))
        val first = file.findElementAt(start)?.let(Refactor::statementOf)
        val last = file.findElementAt(end - 1)?.let(Refactor::statementOf)
        if (first == null || last == null || first.parent !== last.parent ||
            first.textRange.startOffset != start || last.textRange.endOffset != end
        ) {
            refuse(RattleBundle.message("extract.function.select.one.expression.or.whole.statements.of"))
        }
        val statements = ArrayList<PsiElement>()
        var element: PsiElement? = first
        while (element != null) {
            if (element !is PsiWhiteSpace && element !is PsiComment) statements += element
            if (element === last) break
            element = element.nextSibling
        }
        return statements to false
    }

    // What the code needs

    private fun inside(range: TextRange, element: PsiElement): Boolean = range.contains(element.textRange)

    private fun checkFlow(elements: List<PsiElement>, range: TextRange, function: RtFunction) {
        if (function.isUnsafe) refuse(RattleBundle.message("extract.function.the.code.is.in.an.unsafe.function"))
        var parent: PsiElement? = elements.first().parent
        while (parent != null && parent !== function) {
            if (parent.node.elementType === RtElementTypes.BLOCK_EXPR && parent.node.findChildByType(RtTokens.UNSAFE) != null) {
                refuse(RattleBundle.message("extract.function.the.code.is.in.an.unsafe.block"))
            }
            parent = parent.parent
        }
        for (element in elements) {
            for (node in SyntaxTraverser.astTraverser(element.node)) {
                val psi = node.psi
                if (node.elementType !in FLOW) continue
                // What a closure or an item inside the code does is its own.
                val nested = PsiTreeUtil.findFirstParent(psi, true) {
                    it.node?.elementType === RtElementTypes.LAMBDA_EXPR || it is RtFunction
                }?.takeIf { inside(range, it) }
                when (node.elementType) {
                    RtElementTypes.RETURN_EXPR -> if (nested == null) refuse(RattleBundle.message("extract.function.the.code.returns.from", function.name))
                    RtElementTypes.TRY_EXPR -> if (nested == null) refuse(RattleBundle.message("extract.function.the.code.uses.which.returns.from", function.name))
                    RtElementTypes.AWAIT_EXPR -> if (nested == null) refuse(RattleBundle.message("extract.function.the.code.awaits"))
                    RtElementTypes.PROVE_EXPR -> refuse(RattleBundle.message("extract.function.the.code.states.a.fact.of.with", function.name))
                    RtElementTypes.BREAK_EXPR, RtElementTypes.CONTINUE_EXPR -> if (nested == null) {
                        val label = node.findChildByType(RtTokens.LIFETIME)?.text
                        val loop = PsiTreeUtil.findFirstParent(psi, true) { candidate ->
                            candidate.node?.elementType in LOOPS &&
                                (label == null || PsiTreeUtil.getChildOfType(candidate, RtLabelDecl::class.java)?.name == label)
                        }
                        if (loop == null || !inside(range, loop)) refuse(RattleBundle.message("extract.function.the.code.leaves.a.loop.that.is"))
                    }
                }
            }
        }
    }

    private fun isCopy(type: RtTy): Boolean = when (type) {
        is RtTy.Primitive -> type.name != "str"
        is RtTy.Ref -> !type.isMutable
        is RtTy.Pointer, RtTy.Never -> true
        is RtTy.Tuple -> type.elements.all(::isCopy)
        is RtTy.Array -> isCopy(type.element)
        is RtTy.Adt -> (type.item as? RtItem)?.attributes.orEmpty().any { attribute: RtAttribute ->
            val meta = attribute.meta as? RtMeta
            meta?.metaName == "derive" && WORD.findAll(meta.arguments?.text.orEmpty()).any { it.value == "Copy" }
        }
        else -> false
    }

    /** The place that a variable's name is the start of: `x` in `x.items[0]`, with the whole of it. */
    private fun placeOf(use: Use): PsiElement {
        var place: PsiElement = use.path.parent
        while (true) {
            val parent = place.parent ?: break
            val type = parent.node.elementType
            if ((type === RtElementTypes.FIELD_EXPR || type === RtElementTypes.INDEX_EXPR) && Refactor.firstExpression(parent) === place) {
                place = parent
            } else {
                break
            }
        }
        return place
    }

    private enum class Reading { LENT, LENT_TO_CHANGE, CHANGED, MEMBER, WHOLE }

    private enum class Mode { AS_IT_IS, VALUE, CHANGING_VALUE, LENT, LENT_TO_CHANGE }

    /** What one use of a variable does with it. */
    private fun reading(use: Use, context: RtResolveContext): Reading {
        val own = use.path.parent
        val place = placeOf(use)
        val parent = place.parent ?: return Reading.WHOLE
        val type = parent.node.elementType
        if (Refactor.isAssignment(parent) && Refactor.firstExpression(parent) === place) return Reading.CHANGED
        if (type === RtElementTypes.REF_EXPR) {
            val toChange = parent.node.findChildByType(RtTokens.MUT) != null
            return when {
                toChange -> if (place === own) Reading.LENT_TO_CHANGE else Reading.CHANGED
                place === own -> Reading.LENT
                else -> Reading.MEMBER
            }
        }
        if (type === RtElementTypes.METHOD_CALL_EXPR && Refactor.firstExpression(parent) === place) {
            val method = RtTyping.methodOf(parent, context).firstOrNull()?.element as? RtFunction ?: return Reading.WHOLE
            val self = method.selfParameter as? RtSelfParameter ?: return Reading.WHOLE
            return when {
                !self.isReference -> if (place === own) Reading.WHOLE else Reading.MEMBER
                self.isMutable -> Reading.CHANGED
                else -> Reading.MEMBER
            }
        }
        return if (place === own) Reading.WHOLE else Reading.MEMBER
    }

    private fun plan(file: RtFile, editor: Editor): Plan {
        val (elements, isExpression) = selected(file, editor)
        val range = TextRange(elements.first().textRange.startOffset, elements.last().textRange.endOffset)
        val function = Refactor.functionOf(elements.first())?.takeIf { it.block != null && inside(it.block!!.textRange, elements.first()) }
            ?: refuse(RattleBundle.message("extract.function.the.code.is.in.no.functions.body"))
        if (function.owner is RtTraitItem) refuse(RattleBundle.message("extract.function.a.traits.own.methods.are.set.by"))
        checkFlow(elements, range, function)
        val context = RtResolveContext()
        val body = function.block!!
        val impl = function.owner as? RtImplItem

        // The variables from outside, in the order in which the code names them.
        val uses = LinkedHashMap<PsiElement, MutableList<Use>>()
        for (element in elements) {
            for (use in Refactor.locals(element)) {
                if (!inside(range, use.target)) uses.getOrPut(use.target) { ArrayList() } += use
            }
        }
        val loose = LinkedHashSet<PsiElement>()
        for (name in elements.flatMap { Refactor.looseNames(it) }.toSet()) {
            val variable = Refactor.variableNamed(elements.first(), name) ?: continue
            if (!inside(range, variable)) {
                uses.getOrPut(variable) { ArrayList() }
                loose += variable
            }
        }
        val after = Refactor.locals(body).filter { it.path.textRange.startOffset >= range.endOffset }
        val looseAfter = Refactor.looseNames(body, range.endOffset)
        // A loop around the code runs it again, with the variable as this turn leaves it.
        fun turnsAgain(variable: PsiElement): Boolean = PsiTreeUtil.findFirstParent(elements.first(), true) {
            it.node?.elementType in LOOPS && PsiTreeUtil.isAncestor(function, it, true) && !PsiTreeUtil.isAncestor(it, variable, true)
        } != null

        fun usedAfter(variable: PsiElement, name: String): Boolean =
            after.any { it.target === variable } || name in looseAfter && variable !is RtSelfParameter || turnsAgain(variable)

        var receiver: String? = null
        val selfRewrites = ArrayList<Pair<TextRange, String>>()
        val inputs = ArrayList<Input>()
        var references = 0
        var needsImpl = false
        for ((variable, own) in uses) {
            val isSelf = variable is RtSelfParameter
            val name = if (isSelf) "self" else (variable as RtBindingPat).name ?: continue
            val type = RtTyping.typeOfDeclaration(variable, context)
            val written = Refactor.written(type) ?: refuse(RattleBundle.message("extract.function.the.type.of.is.not.known.and", name))
            type.visit { part ->
                if (part is RtTy.Param && impl != null && PsiTreeUtil.isAncestor(impl, part.parameter, true) &&
                    !PsiTreeUtil.isAncestor(function, part.parameter, true)
                ) {
                    needsImpl = true
                } else if (part is RtTy.Param || part is RtTy.SelfOf) {
                    refuse(RattleBundle.message("extract.function.the.type.of.names.a.generic.parameter", name, function.name))
                }
            }
            val readings = own.map { reading(it, context) }
            val isLoose = variable in loose
            val mayChange = if (isSelf) (variable as RtSelfParameter).isMutable else (variable as RtBindingPat).isMutable
            val changed = Reading.CHANGED in readings || Reading.LENT_TO_CHANGE in readings
            val later = usedAfter(variable, name)
            val rewrites = ArrayList<Pair<TextRange, String>>()
            val mode = when {
                // A reference is passed on as it is.
                type is RtTy.Ref -> {
                    if (later && own.any { placeOf(it) === it.path.parent && reading(it, context) == Reading.CHANGED }) {
                        refuse(RattleBundle.message("extract.function.is.set.by.the.code.and.used", name))
                    }
                    references++
                    Mode.AS_IT_IS
                }
                !later -> if (changed && mayChange) Mode.CHANGING_VALUE else Mode.VALUE
                isCopy(type) && !changed -> Mode.VALUE
                isCopy(type) -> refuse(RattleBundle.message("extract.function.is.changed.by.the.code.and.used", name))
                isLoose || Reading.WHOLE in readings ->
                    refuse(RattleBundle.message("extract.function.is.used.after.the.code.so.it", name))
                changed && !mayChange -> refuse(RattleBundle.message("extract.function.is.changed.by.the.code.but.is", name))
                else -> {
                    references++
                    // `&x` in the code is the parameter itself.
                    for (use in own) {
                        val lent = use.path.parent.parent?.takeIf { it.node.elementType === RtElementTypes.REF_EXPR } ?: continue
                        val kind = reading(use, context)
                        if (kind == Reading.LENT || kind == Reading.LENT_TO_CHANGE) rewrites += lent.textRange to name
                    }
                    if (changed) Mode.LENT_TO_CHANGE else Mode.LENT
                }
            }
            if (isSelf) {
                val self = variable as RtSelfParameter
                receiver = when (mode) {
                    // A method that the plugin can't find may change what `&mut self` points to.
                    Mode.AS_IT_IS -> if (self.isMutable && (changed || Reading.WHOLE in readings)) "&mut self" else "&self"
                    Mode.VALUE -> "self"
                    Mode.CHANGING_VALUE -> "mut self"
                    Mode.LENT -> "&self"
                    Mode.LENT_TO_CHANGE -> "&mut self"
                }
                selfRewrites += rewrites
            } else {
                inputs += when (mode) {
                    Mode.AS_IT_IS, Mode.VALUE -> Input(name, "$name: $written", name, rewrites)
                    Mode.CHANGING_VALUE -> Input(name, "mut $name: $written", name, rewrites)
                    Mode.LENT -> Input(name, "$name: &$written", "&$name", rewrites)
                    Mode.LENT_TO_CHANGE -> Input(name, "$name: &mut $written", "&mut $name", rewrites)
                }
            }
        }
        val usesSelfType = elements.any { element -> SyntaxTraverser.astTraverser(element.node).any { it.elementType === RtTokens.SELF_TYPE } }
        if (impl != null && impl.traitRef != null) {
            // An impl of a trait holds the trait's members alone, so the function goes after it.
            if (receiver != null || needsImpl || usesSelfType) refuse(RattleBundle.message("extract.function.the.code.uses.self.or.self.and"))
        } else if (impl != null && receiver == null) {
            receiver = ""
        }
        if (selfRewrites.isNotEmpty()) inputs += Input("self", "", "", selfRewrites)

        // What the code gives the rest of the block.
        var result: String? = null
        var returned: String? = null
        var pattern: String? = null
        var endsWithValue = false
        var resultType: RtTy? = null
        if (isExpression) {
            resultType = Refactor.typeOf(elements[0])
        } else {
            val last = elements.last()
            val isTail = last.node.elementType === RtElementTypes.EXPR_STMT && last.node.findChildByType(RtTokens.SEMICOLON) == null &&
                PsiTreeUtil.skipWhitespacesAndCommentsForward(last)?.text == "}"
            val declared = elements.filter { it.node.elementType === RtElementTypes.LET_STMT }
                .flatMap { PsiTreeUtil.findChildrenOfType(it, RtBindingPat::class.java) }
                .filter { binding -> binding.isDeclaration && Refactor.statementOf(binding)?.let { it in elements } == true }
            val outputs = declared.filter { binding -> after.any { it.target === binding } || binding.name in looseAfter }
                .filter { binding -> Refactor.statementOf(binding)?.parent === elements.first().parent }
            if (isTail) {
                endsWithValue = true
                resultType = Refactor.firstExpression(last)?.let(Refactor::typeOf)
            } else if (outputs.isNotEmpty()) {
                val types = outputs.map { binding ->
                    val type = RtTyping.typeOfBinding(binding, context)
                    Refactor.written(type, allowParameters = receiver != null)
                        ?: refuse(RattleBundle.message("extract.function.the.type.of.is.not.known.for.the.result", binding.name))
                    type
                }
                val names = outputs.map { it.name.orEmpty() }
                val patterns = outputs.map { (if (it.isMutable) "mut " else "") + it.name }
                resultType = if (types.size == 1) types[0] else RtTy.Tuple(types)
                returned = if (names.size == 1) names[0] else names.joinToString(", ", "(", ")")
                pattern = if (patterns.size == 1) patterns[0] else patterns.joinToString(", ", "(", ")")
            }
        }
        if (resultType != null && resultType != RtTy.UNIT) {
            result = if (resultType === RtTy.Never) "!" else Refactor.written(resultType, allowParameters = receiver != null)
                ?: refuse(RattleBundle.message("extract.function.the.type.of.what.the.code.gives"))
            var lends = false
            resultType.visit { if (it is RtTy.Ref) lends = true }
            if (lends && references != 1) refuse(RattleBundle.message("extract.function.the.code.gives.a.reference.and.with", references))
        }
        val anchor: PsiElement = impl?.takeIf { it.traitRef != null } ?: function
        return Plan(range, function, anchor, inputs, receiver, result, returned, pattern, isExpression, endsWithValue)
    }

    // Writing it

    private fun perform(project: Project, editor: Editor, file: RtFile, plan: Plan, name: String) {
        val document = editor.document
        val text = document.charsSequence
        val function = plan.function
        val start = plan.range.startOffset
        val outer = Tree.indentAt(file, plan.anchor.textRange.startOffset)
        val inner = Tree.indentAt(file, start)

        // The code, with what is lent to it under the parameter's name.
        val rewrites = plan.inputs.flatMap { it.rewrites }.sortedByDescending { it.first.startOffset }
        val code = StringBuilder(text.subSequence(start, plan.range.endOffset))
        for ((range, replacement) in rewrites) code.replace(range.startOffset - start, range.endOffset - start, replacement)
        val lines = code.toString().split('\n').mapIndexed { index, line ->
            val bare = if (index > 0) line.removePrefix(inner) else line
            if (bare.isBlank()) "" else outer + Tree.STEP + bare
        }.toMutableList()
        plan.returned?.let { lines += outer + Tree.STEP + it }

        val passed = plan.inputs.filter { it.parameter.isNotEmpty() }
        val parameters = listOfNotNull(plan.receiver?.takeIf { it.isNotEmpty() }) + passed.map { it.parameter }
        val words = (if (function.isConst) "const " else "") + "fn"
        val header = "$words $name(${parameters.joinToString(", ")})" + plan.result?.let { " -> $it" }.orEmpty()
        val made = "\n\n$outer$header {\n${lines.joinToString("\n")}\n$outer}"

        val arguments = passed.joinToString(", ") { it.argument }
        val call = when (plan.receiver) {
            null -> "$name($arguments)"
            "" -> "Self::$name($arguments)"
            else -> "self.$name($arguments)"
        }
        val replacement = when {
            plan.isExpression || plan.endsWithValue -> call
            plan.pattern != null -> "let ${plan.pattern} = $call;"
            else -> "$call;"
        }
        WriteCommandAction.runWriteCommandAction(project, title, null, {
            document.insertString(plan.anchor.textRange.endOffset, made)
            document.replaceString(start, plan.range.endOffset, replacement)
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }, file)
        editor.selectionModel.removeSelection()
        editor.caretModel.moveToOffset(start + replacement.indexOf(name))
    }

    private companion object {
        val WORD = Regex("[A-Za-z_][A-Za-z_0-9]*")
        val LOOPS = setOf(RtElementTypes.FOR_EXPR, RtElementTypes.WHILE_EXPR, RtElementTypes.LOOP_EXPR)
        val FLOW = setOf(
            RtElementTypes.RETURN_EXPR, RtElementTypes.TRY_EXPR, RtElementTypes.AWAIT_EXPR, RtElementTypes.PROVE_EXPR,
            RtElementTypes.BREAK_EXPR, RtElementTypes.CONTINUE_EXPR,
        )
    }
}
