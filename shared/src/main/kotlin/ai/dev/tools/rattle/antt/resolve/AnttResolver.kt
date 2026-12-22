package ai.dev.tools.rattle.antt.resolve

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.project.AnttLibrary
import ai.dev.tools.rattle.antt.project.AnttProjects
import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttElementTypes
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttImportItem
import ai.dev.tools.rattle.antt.psi.AnttModulePath
import ai.dev.tools.rattle.antt.psi.AnttNameRef
import ai.dev.tools.rattle.antt.psi.AnttNamedDecl
import ai.dev.tools.rattle.antt.psi.AnttUseDecl
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.resolve.RtAnttBridge
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil

/** What is being resolved, so that `use` lines that lead through one another in a circle end. */
class AnttResolveContext {
    private val visiting = HashSet<Any>()

    fun <T> guarded(key: Any, otherwise: T, body: () -> T): T {
        if (!visiting.add(key)) return otherwise
        try {
            return body()
        } finally {
            visiting.remove(key)
        }
    }
}

/**
 * What a name of an AnTT file means, after `antt/docs/packaging.md` §1 and §2.2. A module is its file, or
 * for a named block the name on its `mod` line. Nothing is tested for `pub`: an editor leads to a name
 * that the checker would refuse too.
 */
object AnttResolver {
    /** What an entry of a table stands for in the end: a `use` line's name leads to what the line brings. */
    fun targets(entry: PsiElement, context: AnttResolveContext): List<PsiElement> = when (entry) {
        is AnttNameRef -> resolve(entry, context)
        is AnttDefinedName -> {
            val holder = entry.parent
            when {
                holder is AnttUseDecl -> holder.path?.let { path(it, context).lastOrNull() }.orEmpty()
                holder is AnttImportItem -> holder.nameRef?.let { resolve(it, context) }.orEmpty()
                holder is AnttNamedDecl && isModuleLine(holder) && !holder.isNamedBlock ->
                    listOf(childFile(entry.containingFile, entry.name) ?: entry)
                else -> listOf(entry)
            }
        }
        else -> listOf(entry)
    }

    private fun isModuleLine(decl: AnttNamedDecl): Boolean =
        decl.node.elementType === AnttElementTypes.MOD_DECL || decl.node.elementType === AnttElementTypes.MODULE_DECL

    private fun childFile(file: PsiElement?, name: String): AnttFile? {
        val virtual = file?.let(AnttProjects::virtualFile) ?: return null
        return AnttProjects.psi(file.project, AnttProjects.child(virtual, name))
    }

    /** What a name in a table of a file or a block means, with what its globs bring. */
    fun lookup(container: PsiElement, name: String, context: AnttResolveContext, skip: AnttUseDecl? = null): List<PsiElement> =
        // Two modules may pass all of each other's names on: then a name that neither has is asked for once.
        context.guarded(Pair(container, name), emptyList()) { lookupNow(container, name, context, skip) }

    private fun lookupNow(container: PsiElement, name: String, context: AnttResolveContext, skip: AnttUseDecl?): List<PsiElement> {
        val table = AnttScope.table(container)
        val found = LinkedHashSet<PsiElement>()
        for (entry in table.entries[name].orEmpty()) {
            if (skip != null && PsiTreeUtil.isAncestor(skip, entry, false)) continue
            found += targets(entry, context)
        }
        if (found.isEmpty()) {
            for (glob in table.globs) {
                if (glob === skip) continue
                val modules = context.guarded(glob, emptyList()) { glob.path?.let { path(it, context).lastOrNull() }.orEmpty() }
                modules.forEach { found += members(it, name, context) }
            }
        }
        return found.toList()
    }

    /** The name `name` of a module, or the member of a type. */
    fun members(target: PsiElement, name: String, context: AnttResolveContext): List<PsiElement> = when (target) {
        is AnttFile -> lookup(target, name, context).ifEmpty { listOfNotNull(childFile(target, name)) }
        // `Rattle.c.crate.given` and `.needs` are written by the build from the crate's functions.
        is RtFile -> RtAnttBridge.generated(target, name)
        is AnttDefinedName -> {
            val decl = target.parent as? AnttNamedDecl
            val block = decl?.block
            when {
                decl == null || block == null -> emptyList()
                isModuleLine(decl) -> lookup(block, name, context)
                else -> AnttScope.members(decl).filter { it.name == name || name in AnttNames.parts(it.name) }
            }
        }
        else -> emptyList()
    }

    /** Every name of a module, for a list of what may follow its dot. */
    fun allMembers(target: PsiElement, context: AnttResolveContext): Map<String, List<PsiElement>> {
        val container = when (target) {
            is AnttFile -> target
            is AnttDefinedName -> {
                val decl = target.parent as? AnttNamedDecl ?: return emptyMap()
                if (!isModuleLine(decl)) return AnttScope.members(decl).groupBy { it.name }
                decl.block ?: return emptyMap()
            }
            else -> return emptyMap()
        }
        val found = LinkedHashMap<String, List<PsiElement>>()
        for ((name, entries) in AnttScope.table(container).entries) {
            if (entries.none { it is AnttDefinedName && it.name == name || it is AnttNameRef && it.referenceName == name }) continue
            found[name] = entries
        }
        return found
    }

    fun resolve(ref: AnttNameRef, context: AnttResolveContext): List<PsiElement> = context.guarded(ref, emptyList()) {
        val holder = ref.parent
        when (holder) {
            is AnttModulePath -> path(holder, context).getOrNull(holder.segments.indexOf(ref)).orEmpty()
            is AnttImportItem -> item(holder, context)
            else -> term(ref, context)
        }
    }

    // Paths of modules

    /** What each name of a path means. */
    fun path(path: AnttModulePath, context: AnttResolveContext): List<List<PsiElement>> = context.guarded(path, emptyList()) {
        val segments = path.segments
        if (segments.isEmpty()) return@guarded emptyList()
        val names = segments.map { it.referenceName }
        val found = ArrayList<List<PsiElement>>()
        val decl = path.parent as? AnttUseDecl
        // A path's first name is read in the scope of the module that writes it, and then among the libraries.
        var first = if (path.isAbsolute) emptyList() else scoped(path, names[0], decl, context)
        if (first.isEmpty()) {
            val (length, root) = library(path, names)
            if (root != null) {
                // The names on the way to a mount, as `Rattle` and `c` of `Rattle.c.specs`, are folders with no file.
                repeat(length) { found += listOf(root) }
            } else {
                first = emptyList()
            }
        }
        if (found.isEmpty()) found += first
        while (found.size < names.size) {
            val name = names[found.size]
            found += found.last().flatMap { members(it, name, context) }.distinct()
        }
        found
    }

    private fun scoped(place: PsiElement, name: String, own: AnttUseDecl?, context: AnttResolveContext): List<PsiElement> {
        for (container in AnttScope.containers(place)) {
            // A leaf's own name is no candidate for its own first name: `use store.X as store` reads the library.
            val found = lookup(container, name, context, skip = own)
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    /** The library that a path begins at: how many names lead to it, and its root module. */
    private fun library(place: PsiElement, names: List<String>): Pair<Int, PsiElement?> {
        val project = place.project
        val library = AnttProjects.virtualFile(place)?.let(AnttProjects::libraryOf)
        if (library != null) {
            val mount = library.mounts.keys.filter { it.size <= names.size && names.subList(0, it.size) == it }.maxByOrNull { it.size }
            if (mount != null) {
                val mounted: AnttLibrary? = library.mounted(mount)
                AnttProjects.psi(project, mounted?.root)?.let { return mount.size to it }
            }
            if (names[0] == library.name) return 1 to AnttProjects.psi(project, library.root)
        }
        // A crate's `specs` and `proofs` have no project file of their own: the build writes it. So the
        // crates are found by their names, and for a file of theirs or a clause a library is found by its
        // own. A file of a library names only what its project file mounts.
        RtAnttBridge.crateModule(project, names, place)?.let { return it }
        if (library != null) return 0 to null
        AnttProjects.librariesNamed(project, names[0]).firstNotNullOfOrNull { AnttProjects.psi(project, it.root) }?.let { return 1 to it }
        return 0 to null
    }

    /** What each name of a path means that begins at a library, for a place with no AnTT scope: a clause of a Rattle file. */
    fun pathOf(place: PsiElement, names: List<String>, context: AnttResolveContext): List<List<PsiElement>> {
        if (names.isEmpty()) return emptyList()
        val found = ArrayList<List<PsiElement>>()
        val (length, root) = library(place, names)
        if (root != null) repeat(length) { found += listOf(root) } else found += emptyList<PsiElement>()
        while (found.size < names.size) {
            val name = names[found.size]
            found += found.last().flatMap { members(it, name, context) }.distinct()
        }
        return found
    }

    // Lists of `from .. use`

    private fun item(item: AnttImportItem, context: AnttResolveContext): List<PsiElement> {
        val name = item.nameRef?.referenceName ?: return emptyList()
        val before = item.qualifier
        val bases = if (before != null) {
            before.nameRef?.let { resolve(it, context) }.orEmpty()
        } else {
            val decl = item.parent as? AnttUseDecl ?: return emptyList()
            decl.path?.let { path(it, context).lastOrNull() }.orEmpty()
        }
        return bases.flatMap { members(it, name, context) }.distinct()
    }

    // Terms

    private fun term(ref: AnttNameRef, context: AnttResolveContext): List<PsiElement> {
        val name = ref.referenceName
        val qualifier = ref.qualifier
        if (qualifier != null) {
            // A name and a module may share a spelling. Then the type's members cover the module's names.
            val (modules, items) = resolve(qualifier, context).partition(::isModule)
            return items.flatMap { members(it, name, context) }.distinct()
                .ifEmpty { modules.flatMap { members(it, name, context) }.distinct() }
        }
        AnttBinders.binder(ref)?.let { return listOf(it) }
        val found = bare(ref, name, context)
        // Alone the name is the item, and before a dot the module answers too.
        if (ref.nextSibling?.node?.elementType === AnttTokens.DOT) return found
        return found.filterNot(::isModule).ifEmpty { found }
    }

    /** Whether a target is a module: a file, or the name of a named block. */
    fun isModule(target: PsiElement): Boolean =
        target is AnttFile || target is AnttDefinedName && (target.parent as? AnttNamedDecl)?.let(::isModuleLine) == true

    /** A bare name: of the blocks around it, from the nearest, and then of its file. */
    fun bare(place: PsiElement, name: String, context: AnttResolveContext): List<PsiElement> {
        for (container in AnttScope.containers(place)) {
            val found = lookup(container, name, context)
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }
}
