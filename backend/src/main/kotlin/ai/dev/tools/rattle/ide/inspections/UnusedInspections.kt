package ai.dev.tools.rattle.ide.inspections

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtTypeAlias
import ai.dev.tools.rattle.psi.RtUseItem
import ai.dev.tools.rattle.psi.RtUseTree
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.resolve.RtUseResolver
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.lang.ASTNode
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.util.PsiTreeUtil

/**
 * The words of a piece of code: how often each name is written, and the texts that may name one without
 * a token of its own, which are a clause's AnTT and a quoted text with `{name}`.
 */
internal class Words(scope: PsiElement, withoutImports: Boolean = false) {
    private val names = HashMap<String, Int>()
    private val loose = StringBuilder()

    init {
        val all = SyntaxTraverser.astTraverser(scope.node)
        val code = if (withoutImports) all.expand { it.elementType !== RtElementTypes.USE_ITEM } else all
        for (leaf in code.filter { it.firstChildNode == null }) {
            val type = leaf.elementType
            when {
                type === RtTokens.IDENTIFIER -> names.merge(leaf.text.removePrefix("r#"), 1, Int::plus)
                type === RtTokens.ANTT_CODE || type in RtTokens.STRING_LITERALS -> loose.append(leaf.chars).append('\n')
            }
        }
    }

    fun count(name: String): Int = names[name] ?: 0

    /** Whether a text names it as a whole word. */
    fun isInText(name: String): Boolean {
        var at = loose.indexOf(name)
        while (at >= 0) {
            val before = if (at > 0) loose[at - 1] else ' '
            val after = if (at + name.length < loose.length) loose[at + name.length] else ' '
            if (!isWord(before) && !isWord(after)) return true
            at = loose.indexOf(name, at + 1)
        }
        return false
    }

    private fun isWord(c: Char): Boolean = c == '_' || c.isLetterOrDigit()
}

/** A variable or a parameter that nothing reads: no code, no macro, no clause. */
class RattleUnusedVariableInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        val words = HashMap<PsiElement, Words>()
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is RtBindingPat) return
                val name = element.name ?: return
                val identifier = element.nameIdentifier ?: return
                if (name.startsWith("_") || name == "self" || identifier.text.startsWith("r#")) return
                if (RattleNames.mayBeConstant(element)) return
                val scope = scopeOf(element) ?: return
                val isParameter = isParameterOf(element, scope)
                if (isParameter && !mayReport(scope as RtFunction)) return
                val uses = words.getOrPut(scope) { Words(scope) }
                // Its own word is one.
                if (uses.count(name) > 1 || uses.isInText(name)) return
                if (!element.isDeclaration) return
                val kind = if (isParameter) RattleBundle.message("unused.inspections.parameter") else RattleBundle.message("unused.inspections.variable")
                holder.registerProblem(identifier, RattleBundle.message("unused.inspections.is.never.used", kind, name), ProblemHighlightType.LIKE_UNUSED_SYMBOL, UnderscoreFix(name))
            }
        }
    }

    /** The function or the constant that a variable lives in. */
    private fun scopeOf(binding: PsiElement): PsiElement? {
        var element: PsiElement? = binding.parent
        while (element != null && element !is RtFile) {
            val type = element.node.elementType
            // A macro's own text is no code yet.
            if (type === RtElementTypes.TOKEN_TREE || type === RtElementTypes.MACRO_RULES) return null
            if (type === RtElementTypes.FUNCTION || type === RtElementTypes.CONSTANT || type === RtElementTypes.STATIC_ITEM) return element
            element = element.parent
        }
        return null
    }

    private fun isParameterOf(binding: PsiElement, scope: PsiElement): Boolean {
        if (scope !is RtFunction) return false
        val list = scope.parameterList ?: return false
        return PsiTreeUtil.isAncestor(list, binding, true)
    }

    /** A parameter is the function's own to drop only where no trait, no caller from outside and no attribute asks for it. */
    private fun mayReport(function: RtFunction): Boolean {
        if (function.block == null) return false
        val owner = function.owner
        if (owner is RtTraitItem || owner is RtImplItem && owner.traitRef != null) return false
        if (function.node.findChildByType(RtElementTypes.OUTER_ATTR) != null) return false
        if (function.node.findChildByType(RtElementTypes.EXTERN_ABI) != null) return false
        return true
    }

    private class UnderscoreFix(private val name: String) : LocalQuickFix {
        override fun getFamilyName(): String = RattleBundle.message("unused.inspections.start.the.name.with.an.underscore")

        override fun getName(): String = RattleBundle.message("unused.inspections.rename.to", name)

        override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
            val binding = descriptor.psiElement?.parent as? RtBindingPat ?: return
            binding.setName("_$name")
        }
    }
}

/** A `use` that brings a name which the file never writes. */
class RattleUnusedImportInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        val file = holder.file as? RtFile ?: return PsiElementVisitor.EMPTY_VISITOR
        val words by lazy { Words(file, withoutImports = true) }
        // The first name of another import's path may be one that an import brings: `use a::b; use b::c;`.
        val roots by lazy {
            val found = HashMap<String, Int>()
            for (item in PsiTreeUtil.findChildrenOfType(file, RtUseItem::class.java)) root(item)?.let { found.merge(it, 1, Int::plus) }
            found
        }
        // The files of `mod name;` see this one's imports through `super`.
        val hasChildren by lazy { PsiTreeUtil.findChildOfType(file, RtModDecl::class.java) != null }
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is RtUseItem || hasChildren) return
                val node = element.node
                // A `pub use` is for others, and an attribute may be a condition or an allowance.
                if (node.findChildByType(RtElementTypes.VISIBILITY) != null || node.findChildByType(RtElementTypes.OUTER_ATTR) != null) return
                if (PsiTreeUtil.findFirstParent(element) { it.node?.elementType === RtElementTypes.TOKEN_TREE || it.node?.elementType === RtElementTypes.MACRO_RULES } != null) return
                val leaves = element.useTree?.leaves ?: return
                for (leaf in leaves) {
                    if (leaf.isGlob) continue
                    val name = leaf.importedName ?: continue
                    if (name == "_" || name == "self" || name == "crate" || name == "super") continue
                    val own = if (root(element) == name) 1 else 0
                    if (words.count(name) > 0 || (roots[name] ?: 0) > own || words.isInText(name)) continue
                    val targets = RtUseResolver.targets(leaf, RtResolveContext())
                    // A trait is there for its methods, and what is not found may be anything.
                    if (targets.isEmpty() || targets.any { !isPlain(it) }) continue
                    val at = leaf.alias?.nameIdentifier ?: leaf.nameElement ?: continue
                    holder.registerProblem(at, RattleBundle.message("unused.inspections.unused.import", name), ProblemHighlightType.LIKE_UNUSED_SYMBOL, RemoveImportFix(leaves.size == 1))
                }
            }
        }
    }

    /** The first name of an import's path. */
    private fun root(item: RtUseItem): String? {
        val tree = item.useTree ?: return null
        if (tree.isAbsolute) return null
        return tree.referenceName
    }

    private fun isPlain(target: PsiElement): Boolean =
        target is RtFunction || target is RtStructItem || target is RtEnumItem || target is RtEnumVariant || target is RtTypeAlias ||
            target is ai.dev.tools.rattle.psi.RtConstant || target is ai.dev.tools.rattle.psi.RtStaticItem

    private class RemoveImportFix(private val whole: Boolean) : LocalQuickFix {
        override fun getFamilyName(): String = RattleBundle.message("unused.inspections.remove.the.unused.import")

        override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
            val at = descriptor.psiElement ?: return
            val leaf = PsiTreeUtil.getParentOfType(at, RtUseTree::class.java) ?: return
            val item = PsiTreeUtil.getParentOfType(leaf, RtUseItem::class.java) ?: return
            val file = item.containingFile
            val document = file.viewProvider.document ?: return
            val text = document.charsSequence
            var start: Int
            var end: Int
            if (whole || item.useTree?.leaves?.size == 1) {
                start = item.textRange.startOffset
                end = item.textRange.endOffset
                // The line goes with it, if nothing else is on it.
                var lineStart = start
                while (lineStart > 0 && (text[lineStart - 1] == ' ' || text[lineStart - 1] == '\t')) lineStart--
                if ((lineStart == 0 || text[lineStart - 1] == '\n') && end < text.length && text[end] == '\n') {
                    start = lineStart
                    end++
                }
            } else {
                // One of a group: with the comma after it, or the one before it for the last.
                var top: ASTNode = leaf.node
                while (top.treeParent.elementType !== RtElementTypes.USE_GROUP) top = top.treeParent
                start = top.startOffset
                end = top.textRange.endOffset
                var after = end
                while (after < text.length && text[after].isWhitespace()) after++
                if (after < text.length && text[after] == ',') {
                    end = after + 1
                    while (end < text.length && (text[end] == ' ' || text[end] == '\t')) end++
                    if (end < text.length && text[end] == '\n') {
                        var lineStart = start
                        while (lineStart > 0 && (text[lineStart - 1] == ' ' || text[lineStart - 1] == '\t')) lineStart--
                        if (lineStart > 0 && text[lineStart - 1] == '\n') {
                            start = lineStart
                            end++
                        }
                    }
                } else {
                    var before = start
                    while (before > 0 && text[before - 1].isWhitespace()) before--
                    if (before > 0 && text[before - 1] == ',') start = before - 1
                }
            }
            PsiDocumentManager.getInstance(project).doPostponedOperationsAndUnblockDocument(document)
            document.deleteString(start, end)
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
    }
}

/** The shapes of names: `CamelCase` for types, `snake_case` for functions and variables, `UPPER_CASE` for constants. */
class RattleNamingInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is RtNamedElement) return
                val shape = RattleNames.shapeOf(element) ?: return
                val identifier = element.nameIdentifier ?: return
                val name = identifier.text
                if (name.startsWith("r#") || RattleNames.fits(name, shape) || RattleNames.isAllowed(element)) return
                holder.registerProblem(identifier, RattleBundle.message("unused.inspections.should.be.written.in", RattleNames.kind(element), name, shape.title), ProblemHighlightType.WEAK_WARNING)
            }
        }
    }
}

internal object RattleNames {
    enum class Shape(val title: String) { CAMEL("CamelCase"), SNAKE("snake_case"), UPPER("UPPER_CASE") }

    fun kind(element: RtNamedElement): String = when (element.node.elementType) {
        RtElementTypes.STRUCT_ITEM -> RattleBundle.message("unused.inspections.struct")
        RtElementTypes.ENUM_ITEM -> RattleBundle.message("unused.inspections.enum")
        RtElementTypes.ENUM_VARIANT -> RattleBundle.message("unused.inspections.variant")
        RtElementTypes.TRAIT_ITEM -> RattleBundle.message("unused.inspections.trait")
        RtElementTypes.TYPE_ALIAS -> RattleBundle.message("unused.inspections.type")
        RtElementTypes.TYPE_PARAMETER -> RattleBundle.message("unused.inspections.type.parameter")
        RtElementTypes.FUNCTION -> RattleBundle.message("unused.inspections.function")
        RtElementTypes.MOD_ITEM, RtElementTypes.MOD_DECL -> RattleBundle.message("unused.inspections.module")
        RtElementTypes.NAMED_FIELD -> RattleBundle.message("unused.inspections.field")
        RtElementTypes.CONSTANT, RtElementTypes.CONST_PARAMETER -> RattleBundle.message("unused.inspections.constant")
        RtElementTypes.STATIC_ITEM -> RattleBundle.message("unused.inspections.static")
        else -> RattleBundle.message("unused.inspections.variable")
    }

    fun shapeOf(element: RtNamedElement): Shape? = when (element.node.elementType) {
        RtElementTypes.STRUCT_ITEM, RtElementTypes.ENUM_ITEM, RtElementTypes.ENUM_VARIANT, RtElementTypes.TRAIT_ITEM,
        RtElementTypes.TYPE_ALIAS, RtElementTypes.TYPE_PARAMETER,
        -> Shape.CAMEL
        RtElementTypes.FUNCTION, RtElementTypes.MOD_ITEM, RtElementTypes.MOD_DECL, RtElementTypes.NAMED_FIELD -> Shape.SNAKE
        RtElementTypes.BINDING_PAT ->
            if ((element as RtBindingPat).isFieldShorthand || mayBeConstant(element) || !element.isDeclaration) null else Shape.SNAKE
        RtElementTypes.CONSTANT, RtElementTypes.STATIC_ITEM, RtElementTypes.CONST_PARAMETER -> Shape.UPPER
        else -> null
    }

    /**
     * Whether a lone name in a pattern may be a variant or a constant whose declaration is out of sight, as
     * `None` is with no library: it starts with a capital, and is no parameter and no `let`'s whole pattern.
     */
    fun mayBeConstant(binding: RtBindingPat): Boolean {
        if (binding.name?.firstOrNull()?.isUpperCase() != true) return false
        val holder = binding.parent?.node?.elementType
        return holder !== RtElementTypes.VALUE_PARAMETER && holder !== RtElementTypes.LET_STMT
    }

    fun fits(name: String, shape: Shape): Boolean {
        val bare = name.trim('_')
        if (bare.isEmpty()) return true
        return when (shape) {
            // `Utf8_Reader` joins words, but `X86_64` only keeps digits apart.
            // C's own types keep their names: `c_int`.
            Shape.CAMEL -> bare.startsWith("c_") && bare.none { it.isUpperCase() } || bare[0].isUpperCase() && !Regex("[A-Za-z]_|_[A-Za-z]").containsMatchIn(bare)
            Shape.SNAKE -> bare.none { it.isUpperCase() }
            Shape.UPPER -> bare.none { it.isLowerCase() }
        }
    }

    /** Whether the name or something around it has an `allow` for names, or is written for another language. */
    fun isAllowed(element: PsiElement): Boolean {
        var at: PsiElement? = element
        while (at != null) {
            val type = at.node?.elementType
            if (type === RtElementTypes.TOKEN_TREE || type === RtElementTypes.MACRO_RULES || type === RtElementTypes.EXTERN_BLOCK) return true
            if (at.node?.findChildByType(RtElementTypes.EXTERN_ABI) != null) return true
            var child = at.firstChild
            while (child != null) {
                val kind = child.node.elementType
                if ((kind === RtElementTypes.OUTER_ATTR || kind === RtElementTypes.INNER_ATTR) && ALLOWS.containsMatchIn(child.text)) return true
                child = child.nextSibling
            }
            at = if (at is RtFile) null else at.parent
        }
        return false
    }

    private val ALLOWS = Regex("""non_camel_case_types|non_snake_case|non_upper_case_globals|nonstandard_style|no_mangle|export_name|repr\s*\(\s*C""")
}
