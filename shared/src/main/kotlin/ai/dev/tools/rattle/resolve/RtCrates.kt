package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.index.RtCratesIndex
import ai.dev.tools.rattle.index.RtNamesIndex
import ai.dev.tools.rattle.project.RtBuildFile
import ai.dev.tools.rattle.macros.RtMacroExpansions
import ai.dev.tools.rattle.psi.RtExternCrate
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtMacroRules
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtNamedElement
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import java.util.concurrent.ConcurrentHashMap

/**
 * Crates and the files of their modules.
 *
 * A crate is a folder with a `BUILD.bazel` file, whose rule gives its name, and with `src/lib.rt` or
 * `src/main.rt`, its root. `mod name;` in a module is the file `name.rt` or `name/mod.rt` of the module's
 * folder.
 */
object RtCrates {
    private val ROOT_NAMES = listOf("lib.rt", "main.rt")

    private fun virtualFile(file: RtFile): VirtualFile? = file.originalFile.virtualFile ?: file.viewProvider.virtualFile

    private fun psi(project: Project, file: VirtualFile?): RtFile? =
        file?.takeIf { it.isValid }?.let { PsiManager.getInstance(project).findFile(it) } as? RtFile

    /** The root of the crate that a file is of: the `lib.rt` or `main.rt` of the nearest `src` above it. */
    fun rootFile(file: VirtualFile): VirtualFile? {
        var fallback: VirtualFile? = null
        var directory = file.parent
        while (directory != null) {
            val root = if (file.parent == directory && file.name in ROOT_NAMES) {
                file
            } else {
                ROOT_NAMES.firstNotNullOfOrNull { directory!!.findChild(it) }
            }
            if (root != null) {
                if (directory.name == "src") return root
                if (fallback == null) fallback = root
            }
            directory = directory.parent
        }
        return fallback
    }

    fun rootOf(file: RtFile): RtFile? = virtualFile(file)?.let(::rootFile)?.let { psi(file.project, it) }

    /** The folder of a crate, which has its `BUILD.bazel`. */
    private fun crateDirectory(root: VirtualFile): VirtualFile? =
        root.parent?.let { if (it.name == "src") it.parent ?: it else it }

    /** The folder with the files of a module's `mod name;` lines. */
    private fun childDirectory(module: PsiElement): VirtualFile? = when (module) {
        is RtFile -> virtualFile(module)?.let { file ->
            val directory = file.parent
            if (file.name == "mod.rt" || rootFile(file) == file) directory else directory?.findChild(file.nameWithoutExtension)
        }
        is RtModItem -> module.name?.let { name -> RtModules.containing(module)?.let(::childDirectory)?.findChild(name) }
        else -> null
    }

    /** The file of `mod name;`. */
    fun fileOf(declaration: RtModDecl): RtFile? {
        val name = declaration.name ?: return null
        val module = RtModules.containing(declaration) ?: return null
        val project = declaration.project
        val path = declaration.attributes.firstOrNull { it.attributeName == "path" }?.text?.let { PATH.find(it)?.groupValues?.get(1) }
        if (path != null) {
            val base = (declaration.containingFile.originalFile.virtualFile)?.parent ?: return null
            return psi(project, base.findFileByRelativePath(path))
        }
        val directory = childDirectory(module) ?: return null
        return psi(project, directory.findChild("$name.rt") ?: directory.findChild(name)?.findChild("mod.rt"))
    }

    private val PATH = Regex("""path\s*=\s*"([^"]*)"""")

    /**
     * Where the files of a module's `mod name;` lines go: a folder that exists, and the folders to pass
     * from it, which may not exist yet.
     */
    fun childPlace(module: PsiElement): Pair<VirtualFile, List<String>>? = when (module) {
        is RtFile -> virtualFile(module)?.let { file ->
            val directory = file.parent ?: return null
            if (file.name == "mod.rt" || rootFile(file) == file) directory to emptyList() else directory to listOf(file.nameWithoutExtension)
        }
        is RtModItem -> {
            val name = module.name
            val outer = RtModules.containing(module)?.let(::childPlace)
            if (name == null || outer == null) null else outer.first to (outer.second + name)
        }
        else -> null
    }

    /** Whether `mod name;` has its file: Rattle's, or one of the Rust dialect. */
    fun hasFile(declaration: RtModDecl): Boolean {
        if (fileOf(declaration) != null) return true
        val name = declaration.name ?: return true
        if (declaration.attributes.any { it.attributeName == "path" }) return false
        val place = RtModules.containing(declaration)?.let(::childPlace) ?: return true
        var directory: VirtualFile = place.first
        for (folder in place.second) directory = directory.findChild(folder) ?: return false
        return directory.findChild("$name.rs") != null || directory.findChild(name)?.findChild("mod.rs") != null
    }

    /** The module whose `mod name;` line is this file: what `super` means at the file's top. */
    fun parentModule(file: RtFile): PsiElement? = CachedValuesManager.getCachedValue(file) {
        CachedValueProvider.Result.create(
            declarationOf(file)?.let { RtModules.containing(it) }, PsiModificationTracker.MODIFICATION_COUNT,
            VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
        )
    }

    /** The `mod name;` line that makes a file a module. */
    fun declarationOf(file: RtFile): RtModDecl? {
        val virtual = virtualFile(file) ?: return null
        val root = rootFile(virtual) ?: return null
        if (root == virtual) return null
        val name = if (virtual.name == "mod.rt") virtual.parent.name else virtual.nameWithoutExtension
        val rootDirectory = root.parent
        var directory = if (virtual.name == "mod.rt") virtual.parent.parent else virtual.parent
        // The line may be in a `mod a { .. }` of a file further up, so each folder up to the root's is tried.
        while (directory != null) {
            val candidates = ArrayList<VirtualFile>()
            if (directory == rootDirectory) candidates += root
            directory.findChild("mod.rt")?.let { candidates += it }
            directory.parent?.findChild(directory.name + ".rt")?.let { candidates += it }
            for (candidate in candidates) {
                if (candidate == virtual) continue
                val psi = psi(file.project, candidate) ?: continue
                for (declaration in PsiTreeUtil.collectElementsOfType(psi, RtModDecl::class.java)) {
                    if (declaration.name == name && fileOf(declaration)?.let(::virtualFile) == virtual) return declaration
                }
            }
            if (directory == rootDirectory) break
            directory = directory.parent
        }
        return null
    }

    /** The roots of the project's crates of a name. */
    private fun rootsNamed(project: Project, name: String): List<VirtualFile> {
        val cache = CachedValuesManager.getManager(project).getCachedValue(project) {
            CachedValueProvider.Result.create(
                ConcurrentHashMap<String, List<VirtualFile>>(),
                PsiModificationTracker.MODIFICATION_COUNT, VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
            )
        }
        return cache.computeIfAbsent(name) {
            RtCratesIndex.files(project, name)
                .mapNotNull { build -> build.parent?.findChild("src")?.let { src -> ROOT_NAMES.firstNotNullOfOrNull { src.findChild(it) } } }
                .sortedBy { it.path }
        }
    }

    /** The folders of the project's crates of a name: where each has its `BUILD.bazel`. */
    fun foldersNamed(project: Project, name: String): List<VirtualFile> =
        RtCratesIndex.files(project, name).mapNotNull { it.parent }.distinct().sortedBy { it.path }

    /** The folder of the crate that a file belongs to: the nearest one above it with a `BUILD.bazel`. */
    fun crateFolder(file: VirtualFile): VirtualFile? {
        var folder = if (file.isDirectory) file else file.parent
        while (folder != null) {
            if (RtBuildFile.FILE_NAMES.any { folder!!.findChild(it) != null }) return folder
            folder = folder.parent
        }
        return rootFile(file)?.let(::crateDirectory)
    }

    /** The root file of the crate in a folder. */
    fun rootIn(project: Project, folder: VirtualFile): RtFile? =
        psi(project, (folder.findChild("src") ?: folder).let { src -> ROOT_NAMES.firstNotNullOfOrNull { src.findChild(it) } })

    /** The labels of the crates that the crate of [root] depends on. */
    private fun dependencies(project: Project, root: VirtualFile): List<RtBuildFile.Label> {
        val directory = crateDirectory(root) ?: return emptyList()
        val build = RtBuildFile.FILE_NAMES.firstNotNullOfOrNull { directory.findChild(it) } ?: return emptyList()
        val psi = PsiManager.getInstance(project).findFile(build)
        val rules = if (psi != null) {
            CachedValuesManager.getCachedValue(psi) { CachedValueProvider.Result.create(RtBuildFile.parse(psi.text), psi) }
        } else {
            RtBuildFile.parse(VfsUtilCore.loadText(build))
        }
        return rules.flatMap { it.deps + it.testDeps }.mapNotNull(RtBuildFile::label)
    }

    /**
     * The roots of the crates called [name] that the code at [place] may mean. If the project has several,
     * those that the place's crate lists in its `deps` are taken.
     */
    fun crateNamed(place: PsiElement, name: String): List<PsiElement> {
        val project = place.project
        val roots = rootsNamed(project, name)
        if (roots.isEmpty()) return emptyList()
        var chosen = roots
        if (roots.size > 1) {
            val own = (place.containingFile?.originalFile as? RtFile)?.let(::virtualFile)?.let(::rootFile)
            if (own != null) {
                val labels = dependencies(project, own).filter { it.crateName == name }
                val listed = roots.filter { root ->
                    val path = crateDirectory(root)?.path ?: return@filter false
                    labels.any { label ->
                        val packagePath = label.packagePath
                        if (packagePath == null) crateDirectory(own)?.path == path else packagePath.isEmpty() || path.endsWith("/$packagePath")
                    }
                }
                if (listed.isNotEmpty()) chosen = listed
            }
        }
        return chosen.mapNotNull { psi(project, it) }
    }

    /** The root of the crate that `extern crate name;` names. */
    fun externCrate(declaration: RtExternCrate): RtFile? =
        declaration.name?.let { crateNamed(declaration, it) }?.firstOrNull() as? RtFile

    /** The name of the crate that a file is of, as its `BUILD.bazel` or else its folder gives it. */
    fun crateName(file: RtFile): String? {
        val root = virtualFile(file)?.let(::rootFile) ?: return null
        val directory = crateDirectory(root) ?: return null
        val build = RtBuildFile.FILE_NAMES.firstNotNullOfOrNull { directory.findChild(it) }
        val rules = build?.let { RtBuildFile.parse(VfsUtilCore.loadText(it)) }.orEmpty()
        return (rules.firstOrNull { it.kind.startsWith("rattle_") } ?: rules.firstOrNull())?.crateName ?: directory.name
    }

    /**
     * What [name] means with no `use`: `core`'s prelude has `Option`, `Some`, `Clone`, `assert!` and the
     * like, and `std`'s has `Vec`, `String`, `println!` and others.
     */
    fun prelude(place: PsiElement, name: String, namespaces: Set<RtNamespace>, context: RtResolveContext): List<PsiElement> =
        context.guarded("prelude:$name", emptyList()) {
            for (crate in PRELUDE_CRATES) {
                for (root in crateNamed(place, crate)) {
                    for (prelude in RtContainers.members(root, "prelude", RtNamespace.TYPES_ONLY, context, associated = false)) {
                        val found = RtContainers.members(prelude, name, namespaces, context, associated = false)
                        if (found.isNotEmpty()) return@guarded found
                    }
                }
            }
            emptyList()
        }

    private val PRELUDE_CRATES = listOf("std", "core")

    /**
     * The files that may have an impl for a type called [name], or with [RtNamesIndex.TRAIT_IMPL] as
     * [kind] of a trait called so: those that the index knows by the name, and those with a call of a
     * macro of another file that writes an impl with that name: see [implWriters].
     */
    fun implFiles(project: Project, kind: String, name: String): Collection<VirtualFile> {
        val found = LinkedHashSet(RtNamesIndex.files(project, kind + name))
        for (macro in implWriters(project, name)) found += RtNamesIndex.files(project, RtNamesIndex.ITEM_CALL + macro)
        return found
    }

    private fun macrosIn(file: RtFile): List<RtMacroRules> =
        PsiTreeUtil.collectElementsOfType(file, RtMacroRules::class.java) + RtMacroExpansions.writtenMacros(file)

    /**
     * The names of the macros whose call may write an impl with [name]: a macro whose rules have the name
     * and `impl`, one whose rules give the name to a macro that writes an impl (`inner!(Card)`), and any
     * macro whose rules call one of these, however deep.
     */
    private fun implWriters(project: Project, name: String): Set<String> {
        if (DumbService.isDumb(project)) return emptySet()
        val cache = CachedValuesManager.getManager(project).getCachedValue(project) {
            CachedValueProvider.Result.create(
                ConcurrentHashMap<String, Set<String>>(),
                PsiModificationTracker.MODIFICATION_COUNT, VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
            )
        }
        cache[name]?.let { return it }
        // Whether a call of a macro of a name may write an impl at all.
        val writes = HashMap<String, Boolean>()
        fun writesImpl(macro: RtMacroRules): Boolean {
            if (RtNamesIndex.words(macro).second) return true
            return RtNamesIndex.calls(macro).any { called ->
                writes[called] ?: run {
                    // A macro that calls itself adds nothing to the answer.
                    writes[called] = false
                    val answer = RtNamesIndex.files(project, RtNamesIndex.MACRO + called)
                        .any { file -> psi(project, file)?.let(::macrosIn).orEmpty().any { it.name == called && writesImpl(it) } }
                    writes[called] = answer
                    answer
                }
            }
        }
        val writers = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        for (definitions in RtNamesIndex.files(project, RtNamesIndex.IMPL_IN_MACRO + name)) {
            for (macro in psi(project, definitions)?.let(::macrosIn).orEmpty()) {
                val own = macro.name ?: continue
                if (name in RtNamesIndex.words(macro).first && writesImpl(macro) && writers.add(own)) queue += own
            }
        }
        // The impl is written where the outermost macro is called.
        while (queue.isNotEmpty()) {
            val inner = queue.removeFirst()
            for (callers in RtNamesIndex.files(project, RtNamesIndex.CALL_IN_MACRO + inner)) {
                for (macro in psi(project, callers)?.let(::macrosIn).orEmpty()) {
                    val own = macro.name ?: continue
                    if (inner in RtNamesIndex.calls(macro) && writers.add(own)) queue += own
                }
            }
        }
        cache[name] = writers
        return writers
    }

    /** The impls of other files for a type called [name]. */
    fun implsNamed(declaration: RtNamedElement, name: String): List<RtImplItem> {
        val project = declaration.project
        val own = declaration.containingFile?.originalFile?.virtualFile
        return implFiles(project, RtNamesIndex.IMPL, name)
            .filter { it != own }
            .sortedBy { it.path }
            .mapNotNull { psi(project, it) }
            .flatMap { RtImpls.inFile(it)[name].orEmpty() }
    }

    /** The impls of other files for a trait called [name]. */
    fun traitImplsNamed(trait: RtNamedElement, name: String): List<RtImplItem> {
        val project = trait.project
        val own = trait.containingFile?.originalFile?.virtualFile
        return implFiles(project, RtNamesIndex.TRAIT_IMPL, name)
            .filter { it != own }
            .sortedBy { it.path }
            .mapNotNull { psi(project, it) }
            .flatMap { file -> RtImpls.inFile(file).values.flatten().filter { it.traitPath?.referenceName == name } }
    }

    /** The module of an element as a path, such as `shapes::round`, which starts with its crate's name. */
    fun modulePath(element: PsiElement): String? {
        val file = element.containingFile?.originalFile as? RtFile ?: return null
        val virtual = virtualFile(file) ?: return null
        val segments = ArrayList<String>()
        var module = if (element is RtFile) null else RtModules.containing(element)
        while (module is RtModItem) {
            module.name?.let { segments.add(0, it) }
            module = RtModules.containing(module)
        }
        val root = rootFile(virtual)
        if (root != null && root != virtual) {
            val relative = VfsUtilCore.getRelativePath(virtual, root.parent)?.removeSuffix(".rt")?.removeSuffix("/mod")
            if (relative != null) segments.addAll(0, relative.split('/'))
        }
        val crate = crateName(file) ?: return segments.joinToString("::").ifEmpty { null }
        return (listOf(crate) + segments).joinToString("::")
    }

    private fun macros(place: PsiElement, name: String): List<Pair<RtMacroRules, VirtualFile>> {
        val project = place.project
        return RtNamesIndex.files(project, RtNamesIndex.MACRO + name).sortedBy { it.path }.flatMap { file ->
            val psi = psi(project, file) ?: return@flatMap emptyList()
            // Those that the file's macros write are its macros too.
            (PsiTreeUtil.collectElementsOfType(psi, RtMacroRules::class.java) + RtMacroExpansions.writtenMacros(psi))
                .filter { it.name == name }.map { it to file }
        }
    }

    /** A macro of another file: one of the same crate, or else one that a crate exports. */
    fun macroNamed(place: PsiElement, name: String): List<PsiElement> {
        val found = macros(place, name)
        if (found.isEmpty()) return emptyList()
        val own = place.containingFile?.originalFile?.virtualFile?.let(::rootFile)
        val sameCrate = found.filter { own != null && rootFile(it.second) == own }.map { it.first }
        if (sameCrate.isNotEmpty()) return sameCrate
        return found.map { it.first }.filter { it.hasAttribute("macro_export") }
    }

    /** The macros with `#[macro_export]` of the crate of [root], which are names of the root itself. */
    fun exportedMacros(root: RtFile, name: String): List<PsiElement> {
        val virtual = virtualFile(root) ?: return emptyList()
        if (rootFile(virtual) != virtual) return emptyList()
        return macros(root, name).filter { rootFile(it.second) == virtual && it.first.hasAttribute("macro_export") }.map { it.first }
    }
}
