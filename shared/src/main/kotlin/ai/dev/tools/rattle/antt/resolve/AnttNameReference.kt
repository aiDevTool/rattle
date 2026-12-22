package ai.dev.tools.rattle.antt.resolve

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttNameRef
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.resolve.RtAnttBridge
import ai.dev.tools.rattle.resolve.RtProofState
import ai.dev.tools.rattle.resolve.RtProofs
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.psi.impl.source.tree.LeafElement

/** The reference of a name in an AnTT file to what it means: a declaration, a module's file, or the binder of a variable. */
class AnttNameReference(element: AnttNameRef) :
    PsiPolyVariantReferenceBase<AnttNameRef>(element, TextRange(0, element.textLength), true) {

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> =
        ResolveCache.getInstance(element.project).resolveWithCaching(this, RESOLVER, false, incompleteCode)

    /** A variable's binder refers to nothing but itself, which is no usage of it. */
    val isBinder: Boolean get() = multiResolve(false).singleOrNull()?.element === element

    override fun handleElementRename(newName: String): PsiElement {
        // A name that reaches its target by another spelling stays: an alias, or `+` for `◌+◌`.
        // A module's file is renamed with its `.antt`, which is no part of the module's name.
        val target = multiResolve(false).firstOrNull()?.element
        if (target is AnttDefinedName && target.name != element.referenceName) return element
        val written = element.referenceName
        val plain = newName.removePrefix("r#")
        if (target is RtNamedElement) {
            // `vec-find-given` names the function `find`, and keeps what stands around its name.
            val parts = written.split('-').toMutableList()
            val root = RtAnttBridge.crateRoot(target)
            val index = root?.let { RtAnttBridge.generatedPart(it, written) }
                ?: parts.lastIndexOf(target.name?.removePrefix("'")).takeIf { it >= 0 }
                ?: return element
            // A label has its `'` in Rattle alone: `'scan` is the loop of `loop-scan`.
            if (parts[index] != target.name?.removePrefix("'")) return element
            parts[index] = plain.removePrefix("'")
            (element.firstChild?.node as? LeafElement)?.replaceWithText(parts.joinToString("-"))
            return element
        }
        if (target == null && '-' in written) {
            // Once the line that brings `find-given` is rewritten, the name leads nowhere until the function
            // has its new name too. The line now brings the same name with one part changed.
            val parts = written.split('-')
            val brought = AnttScope.containers(element).flatMap { AnttScope.table(it).entries.keys }.firstOrNull { name ->
                val others = name.split('-')
                others.size == parts.size && others.indices.count { others[it] != parts[it] } == 1 &&
                    others.indices.all { others[it] == parts[it] || others[it] == plain }
            }
            if (brought != null) {
                (element.firstChild?.node as? LeafElement)?.replaceWithText(brought)
                return element
            }
        }
        (element.firstChild?.node as? LeafElement)?.replaceWithText(AnttNames.spell(newName.removeSuffix(".antt")))
        return element
    }

    override fun getVariants(): Array<Any> = emptyArray()

    override fun equals(other: Any?): Boolean = other is AnttNameReference && other.element === element

    override fun hashCode(): Int = element.hashCode()

    private companion object {
        val RESOLVER = ResolveCache.PolyVariantResolver<AnttNameReference> { reference, _ ->
            // A field of what a function is given names nothing in AnTT's own text: the build writes it for a loop.
            AnttResolver.resolve(reference.element, AnttResolveContext()).ifEmpty { RtProofs.loopTargets(reference.element) }
                // So does a name that is read off a record of the build's, as the `count` of `now.count`.
                .ifEmpty { RtProofState.targets(reference.element) }
                .map { PsiElementResolveResult(it) }.toTypedArray()
        }
    }
}
