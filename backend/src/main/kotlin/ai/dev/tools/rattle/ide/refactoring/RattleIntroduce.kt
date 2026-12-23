package ai.dev.tools.rattle.ide.refactoring

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.ide.intentions.Tree
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtMembers
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtUseItem
import ai.dev.tools.rattle.resolve.RtLexicalScope
import ai.dev.tools.rattle.resolve.RtNamespace
import ai.dev.tools.rattle.resolve.RtPathResolver
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.types.RtLowering
import ai.dev.tools.rattle.types.RtTy
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.lang.refactoring.RefactoringSupportProvider
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Pass
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.IntroduceTargetChooser
import com.intellij.refactoring.RefactoringActionHandler
import com.intellij.refactoring.introduce.inplace.OccurrencesChooser
import com.intellij.refactoring.rename.inplace.VariableInplaceRenamer
import com.intellij.refactoring.util.CommonRefactoringUtil

/** The refactorings of Rattle that the platform asks a language for by name. */
/** The platform asks only the first provider of a language, so this one comes first and keeps what the shared one says. */
class RattleRefactoringSupportProvider : ai.dev.tools.rattle.resolve.RattleSharedRefactoringSupport() {
    override fun getIntroduceVariableHandler(): RefactoringActionHandler = RattleIntroduceVariableHandler()

    override fun getIntroduceConstantHandler(): RefactoringActionHandler = RattleIntroduceConstantHandler()

    override fun getIntroduceParameterHandler(): RefactoringActionHandler = RattleIntroduceParameterHandler()

    override fun getExtractMethodHandler(): RefactoringActionHandler = RattleExtractFunctionHandler()

    override fun getChangeSignatureHandler(): com.intellij.refactoring.changeSignature.ChangeSignatureHandler = RattleChangeSignatureHandler()
}

/** A use of a variable in a piece of code: the variable's declaration, and the path that names it. */
internal class Use(val target: PsiElement, val path: RtPath)

/** What the refactorings ask of the code. */
internal object Refactor {
    private val ASSIGNS = setOf("=", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "<<=", ">>=")

    private val NO_VALUES = setOf(
        RtElementTypes.RETURN_EXPR, RtElementTypes.BREAK_EXPR, RtElementTypes.CONTINUE_EXPR, RtElementTypes.LET_EXPR,
        RtElementTypes.UNDERSCORE_EXPR, RtElementTypes.PROVE_EXPR,
    )

    private val WORDS = setOf(
        "as", "async", "await", "break", "const", "continue", "crate", "dyn", "else", "enum", "extern", "false", "fn", "for", "if",
        "impl", "in", "let", "loop", "match", "mod", "move", "mut", "pub", "ref", "return", "self", "static", "struct", "super",
        "trait", "true", "type", "unsafe", "use", "where", "while",
    )

    /** In tests there is nobody to choose: every occurrence is replaced unless this is cleared. */
    @JvmField var replaceAllInTests: Boolean = true

    /** The name that a test gives what it extracts. */
    @JvmField var nameInTests: String? = null

    val isTest: Boolean get() = ApplicationManager.getApplication().isUnitTestMode

    fun fail(project: Project, editor: Editor, title: String, message: String) =
        CommonRefactoringUtil.showErrorHint(project, editor, message, title, null)

    fun isExpression(element: PsiElement): Boolean = element.node?.elementType in RtElementTypes.EXPRESSIONS

    fun firstExpression(element: PsiElement): PsiElement? = element.node.getChildren(RtElementTypes.EXPRESSIONS).firstOrNull()?.psi

    fun isAssignment(element: PsiElement): Boolean =
        element.node.elementType === RtElementTypes.BINARY_EXPR && Tree.kids(element.node).getOrNull(1)?.text in ASSIGNS

    fun inMacroText(element: PsiElement): Boolean = PsiTreeUtil.findFirstParent(element) {
        val type = it.node?.elementType
        type === RtElementTypes.TOKEN_TREE || type === RtElementTypes.MACRO_RULES
    } != null

    /** Why an expression can't be taken out as a value, if it can't. */
    fun refusal(expression: PsiElement): String? {
        val parent = expression.parent
        return when {
            expression.node.elementType in NO_VALUES -> RattleBundle.message("introduce.this.is.no.value")
            isAssignment(expression) -> RattleBundle.message("introduce.an.assignment.has.no.value")
            parent != null && isAssignment(parent) && firstExpression(parent) === expression -> RattleBundle.message("introduce.this.is.assigned.to")
            parent?.node?.elementType === RtElementTypes.REF_EXPR && parent.node.findChildByType(RtTokens.MUT) != null ->
                RattleBundle.message("introduce.this.is.borrowed.to.be.changed")
            inMacroText(expression) -> RattleBundle.message("introduce.this.is.the.text.of.a.macro")
            else -> null
        }
    }

    /** The expression that is selected, or those around the caret from the innermost out. */
    fun expressions(file: PsiFile, editor: Editor): List<PsiElement> {
        val selection = editor.selectionModel
        if (selection.hasSelection()) {
            val (start, end) = trimmed(editor.document, selection.selectionStart, selection.selectionEnd)
            var element = file.findElementAt(start)
            while (element != null && element !is PsiFile) {
                val range = element.textRange
                if (range.startOffset < start || range.endOffset > end) break
                if (range.startOffset == start && range.endOffset == end && isExpression(element)) return listOf(element)
                element = element.parent
            }
            return emptyList()
        }
        val offset = editor.caretModel.offset
        var leaf = file.findElementAt(offset)
        if (leaf == null || leaf is PsiWhiteSpace || leaf.node.elementType !in VALUE_LEAVES) leaf = file.findElementAt(offset - 1) ?: leaf
        val found = ArrayList<PsiElement>()
        var element = leaf
        while (element != null && element !is PsiFile && element.node.elementType !== RtElementTypes.BLOCK) {
            val isCallee = element.node.elementType === RtElementTypes.PATH_EXPR &&
                element.parent?.node?.elementType === RtElementTypes.CALL_EXPR && firstExpression(element.parent) === element
            if (isExpression(element) && refusal(element) == null && !isCallee && found.none { it.textRange == element.textRange }) found += element
            element = element.parent
        }
        return found
    }

    private val VALUE_LEAVES = com.intellij.psi.tree.TokenSet.orSet(
        com.intellij.psi.tree.TokenSet.create(
            RtTokens.IDENTIFIER, RtTokens.INTEGER_LITERAL, RtTokens.RPAREN, RtTokens.RBRACKET, RtTokens.SELF_VALUE,
        ),
        RtTokens.STRING_LITERALS,
    )

    fun trimmed(document: Document, from: Int, to: Int): Pair<Int, Int> {
        val text = document.charsSequence
        var start = from
        var end = to
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        return start to end
    }

    /** Lets the user choose among several expressions, and goes on with the one. */
    fun choose(editor: Editor, expressions: List<PsiElement>, then: (PsiElement) -> Unit) {
        if (expressions.size == 1 || isTest) return then(expressions.first())
        IntroduceTargetChooser.showChooser(
            editor, expressions,
            object : Pass<PsiElement>() {
                override fun pass(chosen: PsiElement) = then(chosen)
            },
            { it.text.replace(SPACES, " ").let { text -> if (text.length > 60) text.take(57) + "..." else text } },
        )
    }

    /** Asks whether to replace one occurrence or all, and goes on with those. */
    fun chooseOccurrences(editor: Editor, chosen: PsiElement, all: List<PsiElement>, then: (List<PsiElement>) -> Unit) {
        if (all.size <= 1) return then(listOf(chosen))
        if (isTest) return then(if (replaceAllInTests) all else listOf(chosen))
        OccurrencesChooser.simpleChooser<PsiElement>(editor).showChooser(
            chosen, all,
            object : Pass<OccurrencesChooser.ReplaceChoice>() {
                override fun pass(choice: OccurrencesChooser.ReplaceChoice) = then(if (choice == OccurrencesChooser.ReplaceChoice.ALL) all else listOf(chosen))
            },
        )
    }

    val SPACES = Regex("\\s+")

    /** The tokens of a piece of code, which two pieces share if they differ only in their blanks. */
    private fun sameText(element: PsiElement): String = SyntaxTraverser.astTraverser(element.node)
        .filter { it.firstChildNode == null && it.psi !is PsiWhiteSpace && it.psi !is PsiComment }
        .joinToString("\u0001") { it.text }

    /** The expressions of [scope] that are written as [expression] is. */
    fun occurrences(expression: PsiElement, scope: PsiElement): List<PsiElement> {
        val type = expression.node.elementType
        val text = sameText(expression)
        val found = ArrayList<PsiElement>()
        for (node in SyntaxTraverser.astTraverser(scope.node)) {
            if (node.elementType !== type) continue
            val element = node.psi
            if (element === expression || sameText(element) == text && refusal(element) == null) found += element
        }
        // One inside another, as the `a` of `a.a`, can't both be replaced.
        return found.filter { occurrence -> found.none { it !== occurrence && PsiTreeUtil.isAncestor(it, occurrence, true) } }
    }

    /** The statement of a block that holds an element. */
    fun statementOf(element: PsiElement): PsiElement? {
        var current: PsiElement? = element
        while (current != null && current !is PsiFile) {
            if (current.parent?.node?.elementType === RtElementTypes.BLOCK) return current
            current = current.parent
        }
        return null
    }

    fun functionOf(element: PsiElement): RtFunction? = PsiTreeUtil.getParentOfType(element, RtFunction::class.java)

    private fun selfOf(place: PsiElement): PsiElement? {
        var function = functionOf(place)
        while (function != null) {
            function.selfParameter?.let { return it }
            function = functionOf(function)
        }
        return null
    }

    /** The variables and the `self` that a piece of code names, each with the path that names it. */
    fun locals(element: PsiElement): List<Use> {
        val found = ArrayList<Use>()
        val paths = PsiTreeUtil.findChildrenOfType(element, RtPath::class.java) + listOfNotNull(element as? RtPath)
        for (path in paths) {
            if (path.qualifier != null || path.parent is RtPath || path.typeQualifier != null) continue
            if (path.parent?.node?.elementType !== RtElementTypes.PATH_EXPR) continue
            if (path.node.findChildByType(RtTokens.SELF_VALUE) != null) {
                selfOf(path)?.let { found += Use(it, path) }
                continue
            }
            val target = path.reference?.resolve()
            if (target is RtBindingPat && target.isDeclaration) found += Use(target, path)
        }
        return found
    }

    private val FORMAT_NAME = Regex("""\{([A-Za-z_][A-Za-z_0-9]*)""")

    /** The names that a piece of code may read without a path: in a macro's text, a quoted `{name}`, a `Point { x }`. */
    fun looseNames(element: PsiElement, from: Int = 0): Set<String> {
        val found = LinkedHashSet<String>()
        for (leaf in SyntaxTraverser.astTraverser(element.node).filter { it.firstChildNode == null && it.startOffset >= from }) {
            val type = leaf.elementType
            when {
                type in RtTokens.STRING_LITERALS -> FORMAT_NAME.findAll(leaf.chars).forEach { found += it.groupValues[1] }
                type === RtTokens.IDENTIFIER -> {
                    val parent = leaf.treeParent
                    val inText = PsiTreeUtil.findFirstParent(leaf.psi) { it.node?.elementType === RtElementTypes.TOKEN_TREE } != null
                    val isShorthand = parent.elementType === RtElementTypes.STRUCT_LITERAL_FIELD && Tree.kids(parent).size == 1
                    if (inText || isShorthand) found += leaf.text
                }
            }
        }
        return found
    }

    /** The variable that a bare name means at a place. */
    fun variableNamed(place: PsiElement, name: String): RtBindingPat? =
        RtLexicalScope.resolve(place, name, RtNamespace.VALUES_ONLY, RtResolveContext()).firstOrNull() as? RtBindingPat

    fun identifiers(scope: PsiElement): Set<String> =
        SyntaxTraverser.astTraverser(scope.node).filter { it.elementType === RtTokens.IDENTIFIER }.mapTo(HashSet()) { it.text.removePrefix("r#") }

    /** The names that a new variable of [scope] could be taken for: its variables, and the bare names that it reads. */
    fun valueNames(scope: PsiElement): Set<String> {
        val found = HashSet<String>()
        for (node in SyntaxTraverser.astTraverser(scope.node)) {
            val psi = node.psi
            when {
                psi is RtBindingPat -> psi.name?.let { found += it }
                psi is RtPath && psi.qualifier == null && psi.parent !is RtPath -> psi.referenceName?.let { found += it }
            }
        }
        return found + looseNames(scope)
    }

    fun unique(base: String, taken: Set<String>): String {
        if (base !in taken) return base
        var index = 2
        while ("$base$index" in taken) index++
        return "$base$index"
    }

    private val PREFIXES = listOf("get_", "to_", "as_", "into_", "try_", "make_", "create_", "compute_", "find_")
    private val MAKERS = setOf("new", "default", "from", "with_capacity", "empty")

    fun snake(name: String): String {
        val text = StringBuilder()
        for ((index, c) in name.withIndex()) {
            if (c.isUpperCase() && index > 0 && (name[index - 1].isLowerCase() || name[index - 1].isDigit())) text.append('_')
            text.append(c.lowercaseChar())
        }
        return text.toString().trim('_')
    }

    /** A name for the value of an expression, after what it calls or reads. */
    fun suggest(expression: PsiElement): String {
        var value = expression
        while (value.node.elementType in WRAPPERS) value = firstExpression(value) ?: break
        val raw: String? = when (value.node.elementType) {
            RtElementTypes.METHOD_CALL_EXPR, RtElementTypes.FIELD_EXPR -> value.node.findChildByType(RtTokens.IDENTIFIER)?.text
            RtElementTypes.CALL_EXPR -> firstExpression(value)?.let { PsiTreeUtil.getChildOfType(it, RtPath::class.java) }?.let { path ->
                if (path.referenceName in MAKERS) path.qualifier?.referenceName else path.referenceName
            }
            RtElementTypes.PATH_EXPR, RtElementTypes.STRUCT_LITERAL -> PsiTreeUtil.getChildOfType(value, RtPath::class.java)?.referenceName
            RtElementTypes.INDEX_EXPR -> "item"
            else -> null
        } ?: (RtTyping.typeOf(expression) as? RtTy.Adt)?.item?.name
        var name = snake(raw.orEmpty())
        for (prefix in PREFIXES) {
            if (name.startsWith(prefix) && name.length > prefix.length) {
                name = name.removePrefix(prefix)
                break
            }
        }
        if (name.isEmpty() || !name[0].isLetter() && name[0] != '_') name = "value"
        return if (name in WORDS) "${name}_value" else name
    }

    private val WRAPPERS = setOf(
        RtElementTypes.PAREN_EXPR, RtElementTypes.REF_EXPR, RtElementTypes.UNARY_EXPR, RtElementTypes.TRY_EXPR, RtElementTypes.AWAIT_EXPR,
        RtElementTypes.CAST_EXPR,
    )

    /** How a type is written in a signature, if all of it is known and it has a spelling. */
    fun written(type: RtTy, allowParameters: Boolean = true): String? {
        var whole = true
        type.visit {
            when {
                it === RtTy.Unknown || it === RtTy.Integer || it === RtTy.Float || it is RtTy.Function || it is RtTy.Projection -> whole = false
                it is RtTy.Bounded && !it.isDyn -> whole = false
                (it is RtTy.Param || it is RtTy.SelfOf) && !allowParameters -> whole = false
            }
        }
        return if (whole) type.render() else null
    }

    /**
     * The type of an expression. A number with no suffix has the type of the place that it stands in, where
     * the code says that plainly: a declared variable, a parameter, the other side of an operator.
     */
    fun typeOf(expression: PsiElement): RtTy {
        when (expression.node.elementType) {
            RtElementTypes.WHILE_EXPR, RtElementTypes.FOR_EXPR -> return RtTy.UNIT
            RtElementTypes.LOOP_EXPR -> {
                // A loop gives what its `break`s do, and none of them here gives a value.
                val breaks = SyntaxTraverser.astTraverser(expression.node).filter { it.elementType === RtElementTypes.BREAK_EXPR }.toList()
                if (breaks.isEmpty()) return RtTy.Never
                if (breaks.all { it.getChildren(RtElementTypes.EXPRESSIONS).isEmpty() }) return RtTy.UNIT
            }
        }
        val own = RtTyping.typeOf(expression)
        if (own !== RtTy.Integer && own !== RtTy.Float) return own
        return expected(expression) ?: own
    }

    private fun expected(expression: PsiElement): RtTy? {
        val context = RtResolveContext()
        val parent = expression.parent ?: return null
        fun numeric(type: RtTy?): RtTy? = (type as? RtTy.Primitive)?.takeIf { it.name in RtTy.INTEGERS || it.name in RtTy.FLOATS }
        return when (parent.node.elementType) {
            RtElementTypes.PAREN_EXPR, RtElementTypes.UNARY_EXPR -> expected(parent)
            RtElementTypes.LET_STMT, RtElementTypes.CONSTANT, RtElementTypes.STATIC_ITEM ->
                parent.node.getChildren(RtElementTypes.TYPES).firstOrNull()?.let { numeric(RtLowering.lower(it.psi, context)) }
            RtElementTypes.BINARY_EXPR -> {
                val sides = parent.node.getChildren(RtElementTypes.EXPRESSIONS).map { it.psi }
                val sign = Tree.kids(parent.node).getOrNull(1)?.text
                // A shift's two sides may differ.
                if (sides.size != 2 || sign in SHIFTS) return null
                val other = sides.first { it !== expression }
                numeric(RtTyping.typeOf(other)) ?: if (sign in ARITHMETIC) expected(parent) else null
            }
            RtElementTypes.VALUE_ARGUMENT_LIST -> {
                val call = parent.parent ?: return null
                val index = parent.node.getChildren(RtElementTypes.EXPRESSIONS).indexOfFirst { it.psi === expression }
                val function: RtFunction
                var skip = 0
                if (call.node.elementType === RtElementTypes.METHOD_CALL_EXPR) {
                    function = RtTyping.methodOf(call, context).firstOrNull()?.element as? RtFunction ?: return null
                } else {
                    val path = firstExpression(call)?.let { PsiTreeUtil.getChildOfType(it, RtPath::class.java) } ?: return null
                    function = RtPathResolver.resolve(path, context).singleOrNull() as? RtFunction ?: return null
                    if (function.isMethod) skip = 1
                }
                function.valueParameters.getOrNull(index - skip)?.typeElement?.let { numeric(RtLowering.lower(it, context)) }
            }
            RtElementTypes.RETURN_EXPR -> functionOf(parent)?.let { numeric(RtLowering.result(it, context)) }
            RtElementTypes.EXPR_STMT -> {
                // The last expression of a function's body is what it returns.
                val block = parent.parent
                val function = block?.parent as? RtFunction ?: return null
                if (parent.node.findChildByType(RtTokens.SEMICOLON) != null || PsiTreeUtil.skipWhitespacesAndCommentsForward(parent)?.text != "}") return null
                numeric(RtLowering.result(function, context))
            }
            else -> null
        }
    }

    private val SHIFTS = setOf("<<", ">>", "<<=", ">>=")
    private val ARITHMETIC = setOf("+", "-", "*", "/", "%", "&", "|", "^")

    /** Applies replacements to a document, the last first, so that no offset moves under another. */
    fun apply(document: Document, edits: List<Pair<TextRange, String>>) {
        for ((range, text) in edits.sortedByDescending { it.first.startOffset }) document.replaceString(range.startOffset, range.endOffset, text)
    }

    /** Lets the user name what was made, right where it stands. */
    fun rename(project: Project, editor: Editor, file: PsiFile, offset: Int) {
        PsiDocumentManager.getInstance(project).commitDocument(editor.document)
        editor.caretModel.moveToOffset(offset)
        editor.selectionModel.removeSelection()
        if (isTest) return
        val named = PsiTreeUtil.getParentOfType(file.findElementAt(offset), RtBindingPat::class.java) ?: return
        PsiDocumentManager.getInstance(project).doPostponedOperationsAndUnblockDocument(editor.document)
        VariableInplaceRenamer(named, editor).performInplaceRename()
    }
}

/** A handler that starts from the expression at the caret. */
abstract class RattleIntroduceHandler(protected val title: String) : RefactoringActionHandler {
    override fun invoke(project: Project, editor: Editor?, file: PsiFile?, dataContext: DataContext?) {
        if (editor == null || file !is RtFile) return
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        val expressions = Refactor.expressions(file, editor)
        if (expressions.isEmpty()) {
            val message = if (editor.selectionModel.hasSelection()) RattleBundle.message("introduce.the.selection.is.no.expression") else RattleBundle.message("introduce.there.is.no.expression.at.the.caret")
            return Refactor.fail(project, editor, title, message)
        }
        if (!CommonRefactoringUtil.checkReadOnlyStatus(project, file)) return
        Refactor.choose(editor, expressions) { expression ->
            val refusal = Refactor.refusal(expression)
            if (refusal != null) Refactor.fail(project, editor, title, refusal) else introduce(project, editor, file, expression)
        }
    }

    override fun invoke(project: Project, elements: Array<out PsiElement>, dataContext: DataContext?) {}

    protected abstract fun introduce(project: Project, editor: Editor, file: RtFile, expression: PsiElement)
}

/** `let name = expression;` before the statement, with the name where the expression was. */
class RattleIntroduceVariableHandler : RattleIntroduceHandler(RattleBundle.message("introduce.introduce.variable")) {
    override fun introduce(project: Project, editor: Editor, file: RtFile, expression: PsiElement) {
        val statement = Refactor.statementOf(expression)
            ?: return Refactor.fail(project, editor, title, RattleBundle.message("introduce.the.expression.is.not.in.a.block"))
        hoistProblem(expression, statement, statement)?.let { return Refactor.fail(project, editor, title, it) }
        val block = statement.parent
        /** The statement of the block that an occurrence is in, however deep. */
        fun top(occurrence: PsiElement): PsiElement? = generateSequence(occurrence) { it.parent }.firstOrNull { it.parent === block }
        val candidates = Refactor.occurrences(expression, block).filter { occurrence ->
            // One in a loop or a closure of its own is computed anew there, and may give another value.
            occurrence === expression || top(occurrence)?.let { own ->
                generateSequence(occurrence.parent) { it.parent }.takeWhile { it !== own }.none { it.node.elementType in REPEATED }
            } == true
        }
        Refactor.chooseOccurrences(editor, expression, candidates) { chosen ->
            val anchor = chosen.mapNotNull(::top).minByOrNull { it.textRange.startOffset } ?: statement
            val problem = chosen.firstNotNullOfOrNull { hoistProblem(it, top(it) ?: statement, anchor) }
            if (problem != null) return@chooseOccurrences Refactor.fail(project, editor, title, problem)
            perform(project, editor, file, expression, chosen, anchor)
        }
    }

    private val REPEATED = setOf(
        RtElementTypes.WHILE_EXPR, RtElementTypes.FOR_EXPR, RtElementTypes.LOOP_EXPR, RtElementTypes.LAMBDA_EXPR, RtElementTypes.MATCH_ARM,
    )

    /** Why the expression can't be computed once, before the statement [anchor]. */
    private fun hoistProblem(expression: PsiElement, statement: PsiElement, anchor: PsiElement): String? {
        var parent = expression.parent
        while (parent != null && parent !== statement) {
            when (parent.node.elementType) {
                RtElementTypes.WHILE_EXPR -> return RattleBundle.message("introduce.a.loop.computes.its.condition.at.each")
                RtElementTypes.LAMBDA_EXPR -> return RattleBundle.message("introduce.a.closure.computes.this.at.each.call")
                RtElementTypes.MATCH_ARM -> return RattleBundle.message("introduce.this.is.computed.only.where.its.arm")
            }
            parent = parent.parent
        }
        for (use in Refactor.locals(expression)) {
            val declared = use.target.textRange.startOffset
            if (declared >= anchor.textRange.startOffset && !PsiTreeUtil.isAncestor(expression, use.target, false)) {
                return RattleBundle.message("introduce.the.expression.uses.which.is.declared.later", use.path.text)
            }
        }
        return null
    }

    private fun perform(project: Project, editor: Editor, file: RtFile, expression: PsiElement, occurrences: List<PsiElement>, anchor: PsiElement) {
        val function = Refactor.functionOf(anchor) ?: anchor.parent
        val name = Refactor.nameInTests ?: Refactor.unique(Refactor.suggest(expression), Refactor.valueNames(function))
        val document = editor.document
        val start = anchor.textRange.startOffset
        val value = expression.text
        // `make();` as a statement of its own becomes the declaration.
        val whole = occurrences.size == 1 && anchor.node.elementType === RtElementTypes.EXPR_STMT &&
            Refactor.firstExpression(anchor) === expression && anchor.node.findChildByType(RtTokens.SEMICOLON) != null
        WriteCommandAction.runWriteCommandAction(project, title, null, {
            if (whole) {
                document.replaceString(start, anchor.textRange.endOffset, "let $name = $value;")
            } else {
                Refactor.apply(document, occurrences.map { it.textRange to name })
                document.insertString(start, "let $name = $value;\n" + Tree.indentAt(file, start))
            }
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }, file)
        Refactor.rename(project, editor, file, start + "let ".length)
    }
}

/** `const NAME: Type = expression;` before the item, with the name where the expression was. */
class RattleIntroduceConstantHandler : RattleIntroduceHandler(RattleBundle.message("introduce.introduce.constant")) {
    override fun introduce(project: Project, editor: Editor, file: RtFile, expression: PsiElement) {
        constantProblem(expression)?.let { return Refactor.fail(project, editor, title, it) }
        val type = Refactor.written(Refactor.typeOf(expression), allowParameters = false)
            ?: return Refactor.fail(project, editor, title, typeProblem(expression))
        val item = topItem(expression) ?: return Refactor.fail(project, editor, title, RattleBundle.message("introduce.the.expression.is.in.no.item"))
        val container = item.parent
        val candidates = Refactor.occurrences(expression, container).filter { it === expression || constantProblem(it) == null }
        Refactor.chooseOccurrences(editor, expression, candidates) { chosen ->
            val base = Refactor.suggest(expression).uppercase()
            val name = Refactor.nameInTests ?: Refactor.unique(if (base == "VALUE" && isText(expression)) "TEXT" else base, Refactor.identifiers(file))
            val document = editor.document
            // Above the item's comment, which is about the item.
            var first: PsiElement = item
            while (true) {
                val before = first.prevSibling
                val comment = if (before is PsiWhiteSpace && before.text.count { it == '\n' } == 1) before.prevSibling else before
                if (comment !is PsiComment) break
                first = comment
            }
            val start = first.textRange.startOffset
            val value = expression.text
            WriteCommandAction.runWriteCommandAction(project, title, null, {
                // An occurrence may stand above the constant, so the two are written as one change.
                val declaration = TextRange(start, start) to "const $name: $type = $value;\n\n" + Tree.indentAt(file, start)
                Refactor.apply(document, chosen.map { it.textRange to name } + declaration)
                PsiDocumentManager.getInstance(project).commitDocument(document)
            }, file)
            val moved = chosen.filter { it.textRange.endOffset <= start }.sumOf { name.length - it.textLength }
            editor.caretModel.moveToOffset(start + moved + "const ".length)
            editor.selectionModel.removeSelection()
        }
    }

    private fun isText(expression: PsiElement): Boolean = expression.node.firstChildNode?.elementType in RtTokens.STRING_LITERALS

    private fun typeProblem(expression: PsiElement): String {
        val type = RtTyping.typeOf(expression)
        return if (type === RtTy.Integer || type === RtTy.Float) {
            RattleBundle.message("introduce.a.constant.needs.a.type.and.this.numbers")
        } else {
            RattleBundle.message("introduce.a.constant.needs.a.type.and.this.expressions")
        }
    }

    /** The item of the file or of a module that holds the expression. */
    private fun topItem(expression: PsiElement): PsiElement? {
        var element: PsiElement? = expression
        while (element != null) {
            val parent = element.parent
            if (parent is RtFile || parent is RtMembers && parent.parent is RtModItem) return element
            element = parent
        }
        return null
    }

    companion object {
        private val NOT_CONSTANT = setOf(
            RtElementTypes.LAMBDA_EXPR, RtElementTypes.AWAIT_EXPR, RtElementTypes.TRY_EXPR, RtElementTypes.RETURN_EXPR,
            RtElementTypes.BREAK_EXPR, RtElementTypes.CONTINUE_EXPR, RtElementTypes.MACRO_EXPR, RtElementTypes.WHILE_EXPR,
            RtElementTypes.LOOP_EXPR, RtElementTypes.FOR_EXPR, RtElementTypes.LET_STMT,
        )

        /** Why an expression is not the same whenever it is computed, if it isn't. */
        internal fun constantProblem(expression: PsiElement, forCaller: Boolean = false): String? {
            Refactor.locals(expression).firstOrNull()?.let {
                return RattleBundle.message(if (forCaller) "introduce.the.expression.uses.which.no.caller.can" else "introduce.the.expression.uses.which.no.constant.can", it.path.text)
            }
            if (Refactor.looseNames(expression).isNotEmpty()) {
                return RattleBundle.message(if (forCaller) "introduce.the.expression.may.use.a.variable.which.caller" else "introduce.the.expression.may.use.a.variable.which")
            }
            val nodes = SyntaxTraverser.astTraverser(expression.node)
            if (nodes.any { it.elementType in NOT_CONSTANT }) return RattleBundle.message("introduce.the.expression.cant.be.computed.when.the")
            if (nodes.any { it.elementType === RtTokens.SELF_TYPE }) {
                return RattleBundle.message(if (forCaller) "introduce.the.expression.uses.self.which.a.caller" else "introduce.the.expression.uses.self.which.a.constant")
            }
            return null
        }
    }
}

/** A new parameter in place of an expression, which each call then passes. */
class RattleIntroduceParameterHandler : RattleIntroduceHandler(RattleBundle.message("introduce.introduce.parameter")) {
    override fun introduce(project: Project, editor: Editor, file: RtFile, expression: PsiElement) {
        val function = Refactor.functionOf(expression)?.takeIf { it.block != null && PsiTreeUtil.isAncestor(it.block, expression, true) }
            ?: return Refactor.fail(project, editor, title, RattleBundle.message("introduce.the.expression.is.in.no.functions.body"))
        val owner = function.owner
        if (owner is RtTraitItem || owner is RtImplItem && owner.traitRef != null) {
            return Refactor.fail(project, editor, title, RattleBundle.message("introduce.a.trait.sets.the.parameters.of", function.name))
        }
        RattleIntroduceConstantHandler.constantProblem(expression, forCaller = true)?.let { return Refactor.fail(project, editor, title, it) }
        val type = Refactor.written(Refactor.typeOf(expression))
            ?: return Refactor.fail(project, editor, title, RattleBundle.message("introduce.a.parameter.needs.a.type.and.this"))
        val list = function.parameterList ?: return
        val calls = ArrayList<PsiElement>()
        for (reference in ReferencesSearch.search(function).findAll()) {
            val element = reference.element
            if (element.containingFile !is RtFile || PsiTreeUtil.getParentOfType(element, RtUseItem::class.java) != null) continue
            val call = callOf(element) ?: return Refactor.fail(
                project, editor, title,
                RattleBundle.message("introduce.is.used.without.being.called.in.and", function.name, element.containingFile.name),
            )
            calls += call
        }
        if (!CommonRefactoringUtil.checkReadOnlyStatus(project, calls.map { it.containingFile }.distinct(), false)) return
        val candidates = Refactor.occurrences(expression, function.block!!).filter {
            it === expression || RattleIntroduceConstantHandler.constantProblem(it) == null
        }
        Refactor.chooseOccurrences(editor, expression, candidates) { chosen ->
            val name = Refactor.nameInTests ?: Refactor.unique(Refactor.suggest(expression), Refactor.valueNames(function))
            val value = expression.text
            val edits = HashMap<PsiFile, MutableList<Pair<TextRange, String>>>()
            fun edit(place: PsiElement, range: TextRange, text: String) {
                edits.getOrPut(place.containingFile) { ArrayList() } += range to text
            }
            for (occurrence in chosen) edit(occurrence, occurrence.textRange, name)
            append(list, "$name: $type")?.let { edit(list, it.first, it.second) }
            for (call in calls.distinct()) {
                val arguments = call.node.findChildByType(RtElementTypes.VALUE_ARGUMENT_LIST)?.psi ?: continue
                // A call of the function by itself passes on what it was given.
                val passed = if (PsiTreeUtil.isAncestor(function, call, true)) name else value
                append(arguments, passed)?.let { edit(arguments, it.first, it.second) }
            }
            val documents = PsiDocumentManager.getInstance(project)
            WriteCommandAction.runWriteCommandAction(project, title, null, {
                for ((changed, list) in edits) {
                    val document = documents.getDocument(changed) ?: continue
                    Refactor.apply(document, list)
                    documents.commitDocument(document)
                }
            }, *edits.keys.toTypedArray())
            editor.selectionModel.removeSelection()
        }
    }

    /** The call that a name of the function stands in, as what is called. */
    private fun callOf(element: PsiElement): PsiElement? {
        if (element.node.elementType === RtElementTypes.METHOD_CALL_EXPR) return element
        val parent = element.parent ?: return null
        if (parent.node.elementType === RtElementTypes.METHOD_CALL_EXPR && element !is RtPath) return parent
        var path: PsiElement = element
        while (path.parent is RtPath) path = path.parent
        val expression = path.parent?.takeIf { it.node.elementType === RtElementTypes.PATH_EXPR } ?: return null
        val call = expression.parent?.takeIf { it.node.elementType === RtElementTypes.CALL_EXPR } ?: return null
        return call.takeIf { Refactor.firstExpression(it) === expression }
    }

    /** The edit that puts one more entry at the end of a list in brackets. */
    private fun append(list: PsiElement, entry: String): Pair<TextRange, String>? {
        val kids = Tree.kids(list.node)
        val close = kids.lastOrNull()?.takeIf { it.elementType === RtTokens.RPAREN } ?: return null
        val last = kids.getOrNull(kids.size - 2) ?: return null
        val at = TextRange(last.textRange.endOffset, last.textRange.endOffset)
        return when {
            last.elementType === RtTokens.LPAREN -> at to entry
            last.elementType !== RtTokens.COMMA -> at to ", $entry"
            // A list of several lines ends each one with a comma.
            list.textContains('\n') -> {
                val before = kids.getOrNull(kids.size - 3) ?: return null
                at to "\n" + Tree.indentAt(list.containingFile, before.startOffset) + "$entry,"
            }
            else -> TextRange(last.textRange.endOffset, close.startOffset) to " $entry"
        }
    }
}
