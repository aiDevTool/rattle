package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtBlock
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtItemsOwner
import ai.dev.tools.rattle.psi.RtLabelDecl
import ai.dev.tools.rattle.psi.RtMembers
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtValueParameter
import ai.dev.tools.rattle.macros.RtExpansionKind
import ai.dev.tools.rattle.macros.RtMacroExpansions
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil

/**
 * The names that a place in the code sees, from the nearest outwards: the variables above it, the
 * parameters, the generic parameters, the items of the blocks around it, and its module's items.
 */
object RtLexicalScope {
    interface Visitor {
        /** Declarations that shadow all that comes later. Says whether to stop. */
        fun declarations(elements: List<RtNamedElement>): Boolean

        /** The items of a block or of the module. Says whether to stop. */
        fun items(owner: RtItemsOwner): Boolean
    }

    /** With [itemsOnly], it sees no variable, parameter, label or generic parameter: as an import does. */
    fun walk(place: PsiElement, itemsOnly: Boolean, visitor: Visitor) {
        var previous = place
        var scope = place.parent
        var localsHidden = itemsOnly
        var genericsHidden = itemsOnly
        var labelsHidden = itemsOnly
        while (scope != null && scope !is PsiDirectory) {
            if (scope is RtFile) {
                // What a macro wrote sees what its call sees. Its items are among those of what holds the call.
                val call = scope.expandedFrom
                if (call == null) {
                    visitor.items(scope)
                    return
                }
                previous = call
                scope = call.parent
                continue
            }
            val type = scope.node?.elementType
            when {
                scope is RtBlock -> {
                    if (!localsHidden) {
                        var statement = previous.prevSibling
                        while (statement != null) {
                            if (statement.node.elementType === RtElementTypes.LET_STMT) {
                                if (visitor.declarations(seen(place, bindings(pattern(statement))))) return
                            } else if (statement.node.elementType === RtElementTypes.EXPR_STMT) {
                                // The `let`s that a macro's call writes as statements go on below the call.
                                if (visitor.declarations(seen(place, macroLets(statement)))) return
                            }
                            statement = statement.prevSibling
                        }
                    }
                    if (visitor.items(scope)) return
                }
                scope is RtMembers -> if (scope.parent is RtModItem) {
                    visitor.items(scope)
                    return
                }
                type === RtElementTypes.IF_EXPR || type === RtElementTypes.WHILE_EXPR -> {
                    if (!localsHidden && previous is RtBlock) {
                        val condition = scope.node.getChildren(RtElementTypes.EXPRESSIONS).firstOrNull()?.psi
                        if (visitor.declarations(seen(place, conditionBindings(condition)))) return
                    }
                }
                type === RtElementTypes.BINARY_EXPR -> {
                    if (!localsHidden && previous !== scope.firstChild && scope.node.findChildByType(RtTokens.AND_AND) != null) {
                        if (visitor.declarations(seen(place, conditionBindings(scope.firstChild)))) return
                    }
                }
                type === RtElementTypes.MATCH_ARM -> {
                    if (!localsHidden && !RtElementTypes.PATTERNS.contains(previous.node.elementType)) {
                        val found = ArrayList<RtNamedElement>()
                        if (previous.node.elementType !== RtElementTypes.MATCH_GUARD) {
                            val guard = scope.node.findChildByType(RtElementTypes.MATCH_GUARD)
                            found += conditionBindings(guard?.getChildren(RtElementTypes.EXPRESSIONS)?.firstOrNull()?.psi)
                        }
                        found += bindings(pattern(scope))
                        if (visitor.declarations(seen(place, found))) return
                    }
                }
                type === RtElementTypes.FOR_EXPR -> {
                    if (!localsHidden && previous is RtBlock && visitor.declarations(seen(place, bindings(pattern(scope))))) return
                }
                type === RtElementTypes.LAMBDA_EXPR -> {
                    if (!localsHidden && previous.node.elementType !== RtElementTypes.VALUE_PARAMETER_LIST) {
                        if (visitor.declarations(seen(place, parameters(scope.node.findChildByType(RtElementTypes.VALUE_PARAMETER_LIST)?.psi)))) return
                    }
                    labelsHidden = true
                }
                scope is RtFunction -> {
                    if (!localsHidden && previous.node.elementType !== RtElementTypes.VALUE_PARAMETER_LIST) {
                        if (visitor.declarations(seen(place, parameters(scope.parameterList)))) return
                    }
                }
            }
            if (!labelsHidden && type in LABELED) {
                val label = PsiTreeUtil.getChildOfType(scope, RtLabelDecl::class.java)
                if (label != null && label !== previous && visitor.declarations(seen(place, listOf(label)))) return
            }
            val binder = scope.node?.findChildByType(RtElementTypes.FOR_LIFETIMES)?.psi
            if (binder != null && binder !== previous) {
                if (visitor.declarations(PsiTreeUtil.getChildrenOfTypeAsList(binder, RtNamedElement::class.java))) return
            }
            if (!genericsHidden) {
                val generics = scope.node?.findChildByType(RtElementTypes.TYPE_PARAMETER_LIST)?.psi
                if (generics != null) {
                    if (visitor.declarations(PsiTreeUtil.getChildrenOfTypeAsList(generics, RtNamedElement::class.java))) return
                }
            }
            if (scope is RtItem && !isWrapper(scope)) {
                // An item sees no variable of the code around it, and only a member sees the generic parameters
                // of what holds it.
                localsHidden = true
                labelsHidden = true
                val holder = (scope.parent as? RtMembers)?.parent
                if (holder !is RtImplItem && holder !is RtTraitItem) genericsHidden = true
            }
            previous = scope
            scope = scope.parent
        }
    }

    /** Those of the variables or labels that the name at [place] may mean: the ones of its mark. */
    private fun seen(place: PsiElement, declarations: List<RtNamedElement>): List<RtNamedElement> {
        if (declarations.isEmpty() || declarations.all { RtMacroExpansions.sees(place, it) }) return declarations
        return declarations.filter { RtMacroExpansions.sees(place, it) }
    }

    /** The variables of the `let`s that are statements of what a statement's macro writes, the last one first. */
    private fun macroLets(statement: PsiElement): List<RtNamedElement> {
        val call = statement.firstChild?.takeIf { it.node.elementType === RtElementTypes.MACRO_EXPR } ?: return emptyList()
        val block = RtMacroExpansions.of(call)?.block ?: return emptyList()
        val found = ArrayList<RtNamedElement>()
        var inner = block.lastChild
        while (inner != null) {
            when (inner.node.elementType) {
                RtElementTypes.LET_STMT -> found += bindings(pattern(inner))
                RtElementTypes.EXPR_STMT -> found += macroLets(inner)
            }
            inner = inner.prevSibling
        }
        return found
    }

    /** The function or the alias that the text of an expression's or a type's expansion is put in. */
    private fun isWrapper(item: PsiElement): Boolean {
        val file = item.parent as? RtFile ?: return false
        return file.expandedFrom != null && file.getUserData(RtMacroExpansions.KIND) != RtExpansionKind.ITEMS
    }

    private val LABELED = setOf(
        RtElementTypes.LOOP_EXPR, RtElementTypes.WHILE_EXPR, RtElementTypes.FOR_EXPR, RtElementTypes.BLOCK_EXPR,
    )

    /** The pattern of a `let`, an arm, a `for` or a parameter. */
    fun pattern(owner: PsiElement?): PsiElement? = owner?.node?.getChildren(RtElementTypes.PATTERNS)?.firstOrNull()?.psi

    /** The variables that a pattern declares. Of the alternatives of `A(x) | B(x)`, the first one's are given. */
    fun bindings(pattern: PsiElement?): List<RtNamedElement> {
        if (pattern == null) return emptyList()
        val found = LinkedHashMap<String, RtNamedElement>()
        for (binding in PsiTreeUtil.collectElementsOfType(pattern, RtBindingPat::class.java)) {
            val name = binding.name ?: continue
            if (name !in found && binding.isDeclaration) found[name] = binding
        }
        // A macro's call among the patterns declares what the pattern that it writes declares.
        for (call in macroPatterns(pattern)) {
            for (binding in bindings(RtMacroExpansions.of(call)?.pattern)) {
                val name = binding.name ?: continue
                if (name !in found) found[name] = binding
            }
        }
        return found.values.toList()
    }

    private fun macroPatterns(pattern: PsiElement): List<PsiElement> {
        if (pattern.node.findChildByType(RtTokens.BANG) == null && !pattern.textContains('!')) return emptyList()
        return PsiTreeUtil.collectElements(pattern) { it.node.elementType === RtElementTypes.MACRO_PAT }.toList()
    }

    /** Every binding of the patterns that declares the same variable as [binding]: one for each alternative. */
    fun alternatives(binding: RtBindingPat): List<RtBindingPat> {
        var top: PsiElement = binding
        while (RtElementTypes.PATTERNS.contains(top.parent?.node?.elementType) || top.parent?.node?.elementType === RtElementTypes.FIELD_PAT) {
            top = top.parent
        }
        val name = binding.name ?: return listOf(binding)
        return PsiTreeUtil.collectElementsOfType(top, RtBindingPat::class.java).filter { it.name == name && it.isDeclaration }
    }

    private fun parameters(list: PsiElement?): List<RtNamedElement> {
        if (list == null) return emptyList()
        return PsiTreeUtil.getChildrenOfTypeAsList(list, RtValueParameter::class.java).flatMap { bindings(it.pattern) }
    }

    /** The variables of the `let`s of a condition: `let Some(x) = a && let Some(y) = b`. */
    private fun conditionBindings(condition: PsiElement?): List<RtNamedElement> {
        val node = condition?.node ?: return emptyList()
        return when {
            node.elementType === RtElementTypes.LET_EXPR -> bindings(pattern(condition))
            node.elementType === RtElementTypes.BINARY_EXPR && node.findChildByType(RtTokens.AND_AND) != null ->
                // The later `let` is nearer, so its names come first.
                conditionBindings(condition.lastChild) + conditionBindings(condition.firstChild)
            else -> emptyList()
        }
    }

    /** What [name] means at [place]. */
    fun resolve(
        place: PsiElement,
        name: String,
        namespaces: Set<RtNamespace>,
        context: RtResolveContext,
        itemsOnly: Boolean = false,
    ): List<PsiElement> {
        var found: List<PsiElement> = emptyList()
        walk(place, itemsOnly, object : Visitor {
            override fun declarations(elements: List<RtNamedElement>): Boolean {
                val match = elements.firstOrNull { it.name == name && RtNamespace.fits(it, namespaces) } ?: return false
                found = listOf(match)
                return true
            }

            override fun items(owner: RtItemsOwner): Boolean {
                found = RtModuleScope.lookup(owner, name, namespaces, context)
                return found.isNotEmpty()
            }
        })
        return found
    }

    /** Every name that [place] sees, with what it means. A nearer one hides a farther one of the same name. */
    fun visible(place: PsiElement, namespaces: Set<RtNamespace>, context: RtResolveContext): Map<String, List<PsiElement>> {
        val found = LinkedHashMap<String, List<PsiElement>>()
        walk(place, false, object : Visitor {
            override fun declarations(elements: List<RtNamedElement>): Boolean {
                for (element in elements) {
                    val name = element.name ?: continue
                    if (name !in found && RtNamespace.fits(element, namespaces)) found[name] = listOf(element)
                }
                return false
            }

            override fun items(owner: RtItemsOwner): Boolean {
                for ((name, elements) in RtModuleScope.all(owner, context)) {
                    if (name in found) continue
                    val fitting = elements.filter { RtNamespace.fits(it, namespaces) }
                    if (fitting.isNotEmpty()) found[name] = fitting
                }
                return false
            }
        })
        return found
    }
}
