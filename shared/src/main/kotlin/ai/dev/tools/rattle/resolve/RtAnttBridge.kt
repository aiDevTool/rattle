package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.antt.project.AnttProjects
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.index.RtNamesIndex
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtNamedElement
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScopesCore
import com.intellij.psi.util.PsiTreeUtil

/**
 * Where a crate's Rattle and its AnTT meet (`skills/rattle/SKILL.md`). A crate's folder holds `src/`,
 * `specs/` and `proofs/`. In AnTT the module `Rattle.c.specs` is `specs/Lib.antt` of the crate `c`,
 * `Rattle.c.crate.proofs` is `proofs/Lib.antt`, and `Rattle.c.crate.given` and `.needs` are written by the
 * build: `f-given` and `f-needs` for a function `f`. In a clause `specs.x` is the `x` of the crate's own
 * `specs`, and `types.X` a type, a variant or a constant of the crate.
 *
 * The build also writes `Rattle.c.types` and `Rattle.c.contracts`, and `Rattle.c.crate.goals` and
 * `.contracts`. No file has their text. A name of theirs begins with where its item is: the modules, then
 * for a member `impl` with its type, then the item, all joined by dashes, as in
 * `vec-editing-impl-Vec-T-A-resize-returns-goal` and `fmt-integer-Radix-head`.
 */
object RtAnttBridge {
    const val SPECS = "specs"
    const val PROOFS = "proofs"
    const val TYPES = "types"
    private const val ROOT = "Rattle"

    /** What the build adds to a function's name for what a proof is given and what it has to show. */
    val GENERATED_SUFFIXES = listOf("-given", "-needs")

    /** The modules that the build writes for a crate's own proofs: `Rattle.c.crate.needs`. */
    private val PRIVATE_GENERATED = setOf("given", "needs", "goals", "contracts")

    /** The modules that the build writes for every crate that uses this one: `Rattle.c.types`. */
    private val PUBLIC_GENERATED = setOf(TYPES, "contracts")

    /** What the build adds to a type's name in `types.`: `types.Held-name`. */
    private val TYPE_SUFFIXES = listOf("-name", "-head")

    private fun virtualFile(place: PsiElement): VirtualFile? =
        place.containingFile?.originalFile?.let { it.virtualFile ?: it.viewProvider.virtualFile }

    fun crateFolder(place: PsiElement): VirtualFile? = virtualFile(place)?.let(RtCrates::crateFolder)

    private fun root(project: Project, folder: VirtualFile, area: String): AnttFile? =
        AnttProjects.psi(project, folder.findChild(area)?.findChild(AnttProjects.ROOT_FILE))

    /** The `specs/Lib.antt` of the crate of a place. */
    fun specs(place: PsiElement): AnttFile? = crateFolder(place)?.let { root(place.project, it, SPECS) }

    /** The root file of the crate of a place, be the place in its `src`, its `specs` or its `proofs`. */
    fun crateRoot(place: PsiElement): RtFile? = crateFolder(place)?.let { RtCrates.rootIn(place.project, it) }

    /**
     * The module of a crate that a path's first names lead to, with how many they are: `Rattle.c.specs`,
     * `Rattle.c.crate.proofs`, and for `Rattle.c.crate.given` the crate's own root file.
     */
    fun crateModule(project: Project, names: List<String>, place: PsiElement? = null): Pair<Int, PsiElement>? {
        if (names.size < 3 || names[0] != ROOT) return null
        // Two crates may share a name, as tests do: a file means its own crate first.
        val own = place?.let(::virtualFile)?.let(RtCrates::crateFolder)
        for (folder in RtCrates.foldersNamed(project, names[1]).sortedBy { it != own }) {
            if (names[2] == SPECS) root(project, folder, SPECS)?.let { return 3 to it }
            if (names[2] == "crate" && names.size >= 4) {
                if (names[3] == PROOFS) root(project, folder, PROOFS)?.let { return 4 to it }
                if (names[3] in PRIVATE_GENERATED) RtCrates.rootIn(project, folder)?.let { return 4 to it }
            } else if (names[2] in PUBLIC_GENERATED) {
                RtCrates.rootIn(project, folder)?.let { return 3 to it }
            }
        }
        return null
    }

    private fun inCrate(root: RtFile, name: String): List<PsiElement> {
        val folder = virtualFile(root)?.let(RtCrates::crateFolder) ?: return emptyList()
        val project = root.project
        val scope = GlobalSearchScopesCore.directoryScope(project, folder, true)
        val manager = PsiManager.getInstance(project)
        return RtNamesIndex.files(project, RtNamesIndex.ITEM + name, scope).sortedBy { it.path }
            .mapNotNull { manager.findFile(it) as? RtFile }
            .flatMap { file -> PsiTreeUtil.collectElementsOfType(file, RtNamedElement::class.java).filter { it.name == name } }
    }

    /**
     * What the dashed parts of a generated name lead to from a module, with the part that names it. Modules
     * come first, so `vec-push` is the `push` of a module `vec`; after `impl` the type's name stands among
     * the parts before the member's, as in `impl-Iterator-for-Rows-T-next`. What follows the item is the
     * build's own: `-given`, `-returns-goal`, `-head`.
     */
    private fun decode(module: PsiElement, parts: List<String>, from: Int): Pair<List<PsiElement>, Int>? {
        if (from >= parts.size) return null
        val owner = RtModules.items(module) ?: return null
        val part = parts[from]
        val items = owner.items
        if (part == "impl") {
            val impls = items.filterIsInstance<RtImplItem>()
            for (index in from + 2 until parts.size) {
                val before = parts.subList(from + 1, index)
                // A type without a declaration is written as it stands: `impl-Literal-for-f64-repeated`.
                val found = impls.filter { RtImpls.selfTypeName(it) in before || it.selfType?.text in before }
                    .flatMap { RtContainers.named(it.members, parts[index], RtNamespace.TYPES_AND_VALUES) }
                if (found.isNotEmpty()) return found to index
            }
            return null
        }
        val named = items.filter { it is RtNamedElement && it.name == part }
        for (inner in named) {
            if (inner is RtModItem || inner is RtModDecl) decode(inner, parts, from + 1)?.let { return it }
        }
        val own = named.filter { it !is RtModItem && it !is RtModDecl && it !is RtImplItem }
        if (own.isNotEmpty()) return own to from
        val variants = items.filterIsInstance<RtEnumItem>().flatMap { it.variants }.filter { it.name == part }
        return if (variants.isNotEmpty()) variants to from else null
    }

    /** Which of a generated name's dashed parts names its item: 2 for `vec-impl-push-needs` in a module `vec`. */
    fun generatedPart(root: RtFile, name: String): Int? = decode(root, name.split('-'), 0)?.second

    /**
     * What a name of a generated module is written from: the function of `f-given`, of `m-f-needs` and of
     * `m-impl-T-f-returns-goal`, the type of `m-T-head`.
     */
    fun generated(root: RtFile, name: String): List<PsiElement> {
        // What the build says of a function follows its name, as in `f-given`; in `goals` the name stands alone.
        decode(root, name.split('-'), 0)?.let { return it.first }
        // A function of a module that the root does not name, as one under `#[path]`.
        val suffix = GENERATED_SUFFIXES.firstOrNull { name.endsWith(it) } ?: return emptyList()
        return inCrate(root, name.removeSuffix(suffix)).filterIsInstance<RtFunction>()
    }

    /**
     * What `types.name` means in a clause of a crate: an item of its root or, behind dashes, of a module, as
     * `types.fmt-integer-Radix`; or a variant of one of its enums.
     */
    fun types(place: PsiElement, name: String, context: RtResolveContext): List<PsiElement> {
        val root = crateRoot(place) ?: return emptyList()
        for (candidate in listOf(name) + TYPE_SUFFIXES.filter { name.endsWith(it) }.map { name.removeSuffix(it) }) {
            val found = RtContainers.members(root, candidate, RtNamespace.TYPES_AND_VALUES, context, associated = false)
            if (found.isNotEmpty()) return found
            val variants = inCrate(root, candidate).filterIsInstance<RtEnumVariant>()
            if (variants.isNotEmpty()) return variants
        }
        return decode(root, name.split('-'), 0)?.first.orEmpty().filter { it !is RtFunction }
    }

    /** The members of what a name after `types.` means: `types.fmt.Arguments`. */
    fun typeMembers(targets: List<PsiElement>, name: String, context: RtResolveContext): List<PsiElement> =
        targets.flatMap { RtContainers.members(it, name, RtNamespace.TYPES_AND_VALUES, context) }.distinct()
}
