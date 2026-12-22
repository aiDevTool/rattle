package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttNameRef
import ai.dev.tools.rattle.antt.psi.AnttSignature
import ai.dev.tools.rattle.psi.RtFunction
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.search.GlobalSearchScopesCore
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil

/**
 * A function and what its crate's `proofs` say of it. A definition there answers for a function when its
 * type names what the build writes of it: `find : find-given` gives the function its invariants, and
 * `find-miss : needs.find-returns-clause-miss-goal` shows a goal of its.
 */
object RtProofs {
    /** Whether a place is in the `proofs` of a crate. */
    private fun inProofs(place: PsiElement): Boolean {
        val file = place.containingFile?.originalFile?.virtualFile ?: return false
        val proofs = RtCrates.crateFolder(file)?.findChild(RtAnttBridge.PROOFS) ?: return false
        return file.path.startsWith(proofs.path + "/")
    }

    /** The functions that the definition of a name in a crate's `proofs` answers for. */
    fun functions(name: AnttDefinedName): List<RtFunction> {
        val signature = name.parent as? AnttSignature ?: return emptyList()
        if (signature.definedNames.firstOrNull() !== name || !inProofs(name)) return emptyList()
        return CachedValuesManager.getCachedValue(signature) {
            val type = signature.type
            val found = if (type == null) emptyList() else PsiTreeUtil.findChildrenOfType(type, AnttNameRef::class.java)
                // A name of the build's has the function's among its dashed parts, or is the function's alone.
                .flatMap { ref -> (ref.reference as PsiPolyVariantReference).multiResolve(false).mapNotNull { it.element as? RtFunction } }
                .distinct()
            CachedValueProvider.Result.create(found, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    /** The definitions of the crate's `proofs` that answer for a function, in the order of their files. */
    fun of(function: RtFunction): List<AnttDefinedName> = CachedValuesManager.getCachedValue(function) {
        CachedValueProvider.Result.create(find(function), PsiModificationTracker.MODIFICATION_COUNT)
    }

    private fun find(function: RtFunction): List<AnttDefinedName> {
        val name = function.name ?: return emptyList()
        val proofs = RtAnttBridge.crateFolder(function)?.findChild(RtAnttBridge.PROOFS) ?: return emptyList()
        val project = function.project
        val files = ArrayList<AnttFile>()
        PsiSearchHelper.getInstance(project).processAllFilesWithWord(name, GlobalSearchScopesCore.directoryScope(project, proofs, true), { file ->
            if (file is AnttFile) files += file
            true
        }, true)
        val found = ArrayList<AnttDefinedName>()
        for (file in files.sortedBy { it.virtualFile?.path.orEmpty() }) {
            for (signature in PsiTreeUtil.findChildrenOfType(file, AnttSignature::class.java)) {
                if (signature.type?.text?.contains(name) != true) continue
                val defined = signature.definedNames.firstOrNull() ?: continue
                if (functions(defined).any { it.isEquivalentTo(function) }) found += defined
            }
        }
        return found
    }
}
