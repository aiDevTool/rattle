package ai.dev.tools.rattle.antt.resolve

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttElementTypes
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttNameRef
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.PsiTreeUtil

/**
 * The variables of a term. A term is a flat run of names, so what binds is read off the words around a
 * name: `λ x y.`, `(x y : A)`, `{x : A}`, `let x =`, the pattern of `| p ↦`, and the patterns on the left
 * of a clause's `=`. A name of a pattern that is a constructor in scope binds nothing; any other binds a variable
 * (`skills/antt/SKILL.md`, "Habits to drop").
 */
object AnttBinders {
    private val QUANTIFIERS = setOf("∀", "∃", "∃!", "Σ", "Π")

    private val TELESCOPES = setOf<IElementType>(AnttElementTypes.PARENTHESES, AnttElementTypes.BRACES, AnttElementTypes.INSTANCE_BRACES)

    private enum class Mode { NONE, PARAMETERS, LET }

    /** The name that binds a variable, which is the name itself where it stands in a binder; null for a name that is no variable. */
    fun binder(ref: AnttNameRef): AnttNameRef? {
        val name = ref.text
        var element: PsiElement = ref
        while (true) {
            val parent = element.parent ?: return null
            if (parent is AnttFile) return null
            val type = parent.node.elementType
            if (type !== AnttElementTypes.BLOCK) {
                level(parent, element, ref, name)?.let { return it }
            }
            element = parent
        }
    }

    /** The names before the colon of `(x y : A)`, or nothing for other brackets. */
    private fun telescope(group: PsiElement): List<AnttNameRef> {
        if (group.node.elementType !in TELESCOPES) return emptyList()
        val names = ArrayList<AnttNameRef>()
        var child = group.firstChild?.nextSibling
        while (child != null) {
            val type = child.node.elementType
            when {
                child is AnttNameRef -> names += child
                type === AnttTokens.UNDERSCORE || type === AnttTokens.WHITE_SPACE || type in AnttTokens.COMMENTS -> {}
                type === AnttTokens.COLON -> return names
                else -> return emptyList()
            }
            child = child.nextSibling
        }
        return emptyList()
    }

    private fun names(element: PsiElement): Collection<AnttNameRef> =
        if (element is AnttNameRef) listOf(element) else PsiTreeUtil.findChildrenOfType(element, AnttNameRef::class.java)

    private fun isPatternVariable(candidate: AnttNameRef): Boolean =
        candidate.qualifier == null && candidate.nextSibling?.node?.elementType !== AnttTokens.DOT &&
            !isConstructor(candidate, candidate.referenceName)

    /**
     * Whether a bare name of a pattern is a constructor there. A name that a `use` line brings from a module
     * with no text here, as `suc` of `Prim`, is taken for one.
     */
    private fun isConstructor(place: PsiElement, name: String): Boolean {
        for (container in AnttScope.containers(place)) {
            val entries = AnttScope.table(container).entries[name] ?: continue
            return entries.any { entry ->
                if (entry is AnttDefinedName && !entry.isAlias) return@any entry.kind == "constructor"
                val targets = AnttResolver.targets(entry, AnttResolveContext())
                targets.isEmpty() || targets.any { it is AnttDefinedName && it.kind == "constructor" }
            }
        }
        return false
    }

    /**
     * What binds [name] among the children of [parent], for a place in the child [at]: the last binder
     * before it, or [ref] itself if it stands in a binder there.
     */
    private fun level(parent: PsiElement, at: PsiElement, ref: AnttNameRef, name: String): AnttNameRef? {
        val parentType = parent.node.elementType
        if (parentType === AnttElementTypes.CLAUSE) clause(parent, at, ref, name)?.let { return it }
        var found: AnttNameRef? = null
        var mode = Mode.NONE
        // The names since the last `|` or the start, which a `↦` makes the variables of a pattern.
        val pending = ArrayList<AnttNameRef>()
        var arm: List<AnttNameRef> = emptyList()
        var passed = false
        var child = parent.firstChild
        while (child != null) {
            val type = child.node.elementType
            val isAt = child === at
            if (isAt) passed = true
            when {
                type === AnttTokens.WHITE_SPACE || type in AnttTokens.COMMENTS -> {}
                type === AnttTokens.LAMBDA -> mode = Mode.PARAMETERS
                child is AnttNameRef && child.text in QUANTIFIERS && mode == Mode.NONE -> mode = Mode.PARAMETERS
                type === AnttTokens.LET -> mode = Mode.LET
                mode == Mode.PARAMETERS && (type === AnttTokens.DOT || type === AnttTokens.ARROW || type === AnttTokens.MAPS_TO || type === AnttTokens.COMMA) -> {
                    mode = Mode.NONE
                    pending.clear()
                }
                mode == Mode.PARAMETERS -> {
                    val bound = if (child is AnttNameRef) listOf(child) else telescope(child).ifEmpty { names(child).toList() }
                    for (candidate in bound) {
                        if (candidate.text != name) continue
                        if (candidate === ref) return ref
                        if (!passed) found = candidate
                    }
                }
                mode == Mode.LET -> {
                    if (child is AnttNameRef) {
                        if (child.text == name) {
                            if (child === ref) return ref
                            if (!passed) found = child
                        }
                        mode = Mode.NONE
                    }
                }
                type === AnttTokens.BAR -> {
                    if (passed) return found ?: arm.lastOrNull()
                    pending.clear()
                    arm = emptyList()
                }
                type === AnttTokens.MAPS_TO -> {
                    val variables = pending.filter { it.text == name && isPatternVariable(it) }
                    if (variables.any { it === ref }) return ref
                    if (!passed) arm = variables
                    pending.clear()
                }
                type in TELESCOPES && telescope(child).isNotEmpty() -> {
                    for (candidate in telescope(child)) {
                        if (candidate.text != name) continue
                        if (candidate === ref) return ref
                        if (!passed && !isAt) found = candidate
                    }
                    pending += names(child)
                }
                // The level names of a declaration: `max {𝓁} : ..`, `record Point {ℓ} (A : Type ℓ)`.
                parentType in AnttElementTypes.DECLARATIONS && parentType !== AnttElementTypes.CLAUSE &&
                    parentType !== AnttElementTypes.USE_DECL && type === AnttElementTypes.BRACES -> {
                    for (candidate in PsiTreeUtil.getChildrenOfTypeAsList(child, AnttNameRef::class.java)) {
                        if (candidate.text != name) continue
                        if (candidate === ref) return ref
                        if (!passed) found = candidate
                    }
                }
                else -> pending += names(child)
            }
            child = child.nextSibling
        }
        return found ?: arm.lastOrNull()
    }

    /** The variables of the patterns on the left of a clause's `=`, which hold in all of the clause. */
    private fun clause(clause: PsiElement, at: PsiElement, ref: AnttNameRef, name: String): AnttNameRef? {
        val equals = clause.node.findChildByType(AnttTokens.EQ) ?: return null
        var first = true
        var found: AnttNameRef? = null
        var child = clause.firstChild
        while (child != null && child.node !== equals) {
            for (candidate in names(child)) {
                // The first name is the function's own.
                if (first && candidate === child) {
                    first = false
                    continue
                }
                first = false
                if (candidate.text != name || !isPatternVariable(candidate)) continue
                if (candidate === ref) return ref
                if (found == null) found = candidate
            }
            child = child.nextSibling
        }
        return found
    }
}
