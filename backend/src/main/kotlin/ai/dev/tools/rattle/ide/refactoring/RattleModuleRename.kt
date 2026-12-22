package ai.dev.tools.rattle.ide.refactoring

import ai.dev.tools.rattle.antt.project.AnttProjects
import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.resolve.AnttModules
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.resolve.RtCrates
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiReference
import com.intellij.psi.search.SearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.refactoring.rename.RenamePsiElementProcessor
import com.intellij.refactoring.rename.RenamePsiFileProcessor

/**
 * A module in a file of its own has two names that must agree: the one on its `mod` line and its file's.
 * Renaming the line renames the file: `name.rt`, or the folder of `name/mod.rt`; in AnTT `B.antt`, or the
 * folder of `B/Lib.antt`.
 */
class RattleModuleRenameProcessor : RenamePsiElementProcessor() {
    override fun canProcessElement(element: PsiElement): Boolean =
        element is RtModDecl || element is AnttDefinedName && element.isModuleLine

    override fun prepareRenaming(element: PsiElement, newName: String, allRenames: MutableMap<PsiElement, String>, scope: SearchScope) {
        when (element) {
            is RtModDecl -> {
                // A file that `#[path]` names keeps its name.
                if (element.attributes.any { it.attributeName == "path" }) return
                val file = RtCrates.fileOf(element) ?: return
                moduleFile(file, "mod.rt", "rt", newName)?.let { (target, name) -> allRenames[target] = name }
            }
            is AnttDefinedName -> {
                val file = AnttModules.fileOf(element) ?: return
                moduleFile(file, AnttProjects.ROOT_FILE, "antt", newName)?.let { (target, name) -> allRenames[target] = name }
            }
        }
    }

    /** A path of AnTT names the module's file, and no line: so the file's usages are the line's. */
    override fun findReferences(element: PsiElement, searchScope: SearchScope, searchInCommentsAndStrings: Boolean): Collection<PsiReference> {
        val own = super.findReferences(element, searchScope, searchInCommentsAndStrings)
        val file = (element as? AnttDefinedName)?.let(AnttModules::fileOf) ?: return own
        return own + ReferencesSearch.search(file, searchScope).findAll()
    }

    /** What to rename for a module's file, and to what: the file, or its folder if the file has the folder's fixed name. */
    private fun moduleFile(file: PsiFile, fixedName: String, extension: String, newName: String): Pair<PsiElement, String>? =
        if (file.name == fixedName) file.containingDirectory?.let { it to newName } else file to "$newName.$extension"
}

/** Renaming a module's file renames its `mod` line, and with it what names the module. */
class RattleModuleFileRenameProcessor : RenamePsiFileProcessor() {
    override fun canProcessElement(element: PsiElement): Boolean = element is RtFile || element is AnttFile

    override fun prepareRenaming(element: PsiElement, newName: String, allRenames: MutableMap<PsiElement, String>, scope: SearchScope) {
        super.prepareRenaming(element, newName, allRenames, scope)
        when (element) {
            is RtFile -> {
                if (!newName.endsWith(".rt") || element.name == "mod.rt") return
                val declaration = RtCrates.declarationOf(element) ?: return
                if (declaration.attributes.any { it.attributeName == "path" }) return
                allRenames[declaration] = newName.removeSuffix(".rt")
            }
            is AnttFile -> {
                if (!newName.endsWith(".antt") || element.name == AnttProjects.ROOT_FILE) return
                val line = AnttModules.lineOf(element) ?: return
                allRenames[line] = newName.removeSuffix(".antt")
            }
        }
    }
}
