package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.antt.project.AnttProjects
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.index.RtNamesIndex
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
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
 */
object RtAnttBridge {
    const val SPECS = "specs"
    const val PROOFS = "proofs"
    const val TYPES = "types"
    private const val ROOT = "Rattle"

    /** What the build adds to a function's name for what a proof is given and what it has to show. */
    val GENERATED_SUFFIXES = listOf("-given", "-needs")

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
    fun crateModule(project: Project, names: List<String>): Pair<Int, PsiElement>? {
        if (names.size < 3 || names[0] != ROOT) return null
        for (folder in RtCrates.foldersNamed(project, names[1])) {
            if (names[2] == SPECS) root(project, folder, SPECS)?.let { return 3 to it }
            if (names[2] == "crate" && names.size >= 4) {
                if (names[3] == PROOFS) root(project, folder, PROOFS)?.let { return 4 to it }
                if (names[3] == "given" || names[3] == "needs") RtCrates.rootIn(project, folder)?.let { return 4 to it }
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

    /** The function that `f-given` or `f-needs` is written from. */
    fun generated(root: RtFile, name: String): List<PsiElement> {
        val suffix = GENERATED_SUFFIXES.firstOrNull { name.endsWith(it) } ?: return emptyList()
        return inCrate(root, name.removeSuffix(suffix)).filterIsInstance<RtFunction>()
    }

    /** What `types.name` means in a clause of a crate: an item of its root, or a variant of one of its enums. */
    fun types(place: PsiElement, name: String, context: RtResolveContext): List<PsiElement> {
        val root = crateRoot(place) ?: return emptyList()
        for (candidate in listOf(name) + TYPE_SUFFIXES.filter { name.endsWith(it) }.map { name.removeSuffix(it) }) {
            val found = RtContainers.members(root, candidate, RtNamespace.TYPES_AND_VALUES, context, associated = false)
            if (found.isNotEmpty()) return found
            val variants = inCrate(root, candidate).filterIsInstance<RtEnumVariant>()
            if (variants.isNotEmpty()) return variants
        }
        return emptyList()
    }

    /** The members of what a name after `types.` means: `types.fmt.Arguments`. */
    fun typeMembers(targets: List<PsiElement>, name: String, context: RtResolveContext): List<PsiElement> =
        targets.flatMap { RtContainers.members(it, name, RtNamespace.TYPES_AND_VALUES, context) }.distinct()
}
