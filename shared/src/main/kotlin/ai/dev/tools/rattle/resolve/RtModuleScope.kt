package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.psi.RtExternBlock
import ai.dev.tools.rattle.psi.RtExternCrate
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtItemsOwner
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtUseItem
import ai.dev.tools.rattle.psi.RtUseTree
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker

/** What is being resolved now, so that imports that name each other end. */
class RtResolveContext {
    private val active = HashSet<Any>()

    /** Runs [body], unless it is already running for this [key]: then the answer is [otherwise]. */
    inline fun <T> guarded(key: Any, otherwise: T, body: () -> T): T {
        if (!enter(key)) return otherwise
        try {
            return body()
        } finally {
            leave(key)
        }
    }

    /** How often a question was met inside its own answer. An answer found with no such meeting is whole. */
    var trips = 0
        private set

    fun enter(key: Any): Boolean {
        if (active.add(key)) return true
        trips++
        return false
    }

    fun leave(key: Any) {
        active.remove(key)
    }
}

/**
 * The names that the items of a module declare, or those of a block. An import declares the name that it
 * brings, and a `*` brings every name of what it names.
 */
object RtModuleScope {
    class Declared(
        /** An item, or the [RtUseTree] that imports the name. */
        val names: Map<String, List<PsiElement>>,
        val globs: List<RtUseTree>,
    )

    fun declared(owner: RtItemsOwner): Declared = CachedValuesManager.getCachedValue(owner) {
        CachedValueProvider.Result.create(compute(owner, owner.allItems), PsiModificationTracker.MODIFICATION_COUNT)
    }

    /**
     * What the owner's own text declares, without what its macros write. A macro's name is looked for here:
     * to know what the macros write, their names have to be known first.
     */
    private fun written(owner: RtItemsOwner): Declared = CachedValuesManager.getCachedValue(owner) {
        CachedValueProvider.Result.create(compute(owner, owner.items), PsiModificationTracker.MODIFICATION_COUNT)
    }

    private val namingMacro = ThreadLocal<Int>()

    /**
     * Runs [body] with only what the code's own text declares. The path of a macro's call is resolved so, since
     * what the macros write can't be known before their names are.
     */
    fun <T> beforeExpansion(body: () -> T): T {
        val depth = namingMacro.get() ?: 0
        namingMacro.set(depth + 1)
        try {
            return body()
        } finally {
            namingMacro.set(depth)
        }
    }

    private fun view(owner: RtItemsOwner, namespaces: Set<RtNamespace>?): Declared =
        if (namespaces === RtNamespace.MACROS_ONLY || (namingMacro.get() ?: 0) > 0) written(owner) else declared(owner)

    private fun compute(owner: RtItemsOwner, items: List<RtItem>): Declared {
        val names = LinkedHashMap<String, MutableList<PsiElement>>()
        val globs = ArrayList<RtUseTree>()
        fun add(item: RtItem) {
            when (item) {
                is RtUseItem -> for (leaf in item.useTree?.leaves.orEmpty()) {
                    if (leaf.isGlob) {
                        globs += leaf
                    } else {
                        val name = leaf.importedName ?: continue
                        if (name != "_") names.getOrPut(name) { ArrayList() } += leaf
                    }
                }
                is RtExternBlock -> item.members?.allItems?.forEach(::add)
                is RtExternCrate -> {
                    val name = item.alias?.name ?: item.name ?: return
                    names.getOrPut(name) { ArrayList() } += item
                }
                is RtImplItem -> {}
                is RtNamedElement -> item.name?.let { names.getOrPut(it) { ArrayList() } += item }
            }
        }
        items.forEach(::add)
        return Declared(names, globs)
    }

    /** What [name] means among the owner's items. An import gives what it names, and not itself. */
    fun lookup(owner: RtItemsOwner, name: String, namespaces: Set<RtNamespace>, context: RtResolveContext): List<PsiElement> {
        val declared = view(owner, namespaces)
        val found = LinkedHashSet<PsiElement>()
        for (element in declared.names[name].orEmpty()) {
            if (element is RtUseTree) {
                found += RtUseResolver.targets(element, context).filter { RtNamespace.fits(it, namespaces) }
            } else if (RtNamespace.fits(element, namespaces)) {
                found += element
            }
        }
        if (found.isNotEmpty()) return found.toList()
        for (glob in declared.globs) {
            context.guarded(glob, Unit) {
                for (container in RtUseResolver.globContainers(glob, context)) {
                    found += RtContainers.members(container, name, namespaces, context, associated = false)
                }
            }
        }
        return found.toList()
    }

    /** Every name of the owner's items with what it means, for a list of what can be written. */
    fun all(owner: RtItemsOwner, context: RtResolveContext): Map<String, List<PsiElement>> {
        val declared = view(owner, null)
        val found = LinkedHashMap<String, MutableList<PsiElement>>()
        for ((name, elements) in declared.names) {
            for (element in elements) {
                val targets = if (element is RtUseTree) RtUseResolver.targets(element, context) else listOf(element)
                if (targets.isNotEmpty()) found.getOrPut(name) { ArrayList() } += targets
            }
        }
        for (glob in declared.globs) {
            context.guarded(glob, Unit) {
                for (container in RtUseResolver.globContainers(glob, context)) {
                    for ((name, elements) in RtContainers.allMembers(container, context, associated = false)) {
                        if (name !in declared.names) found.getOrPut(name) { ArrayList() } += elements
                    }
                }
            }
        }
        return found
    }
}
