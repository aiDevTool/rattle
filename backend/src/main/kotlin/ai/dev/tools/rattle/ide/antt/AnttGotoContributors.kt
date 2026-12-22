package ai.dev.tools.rattle.ide.antt

import ai.dev.tools.rattle.antt.index.AnttNamesIndex
import ai.dev.tools.rattle.antt.project.AnttProjects
import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.lang.AnttLanguage
import com.intellij.lang.Language
import com.intellij.navigation.ChooseByNameContributorEx
import com.intellij.navigation.GotoClassContributor
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.project.DumbService
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.Processor
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.FindSymbolParameters
import com.intellij.util.indexing.IdFilter

/** Finds AnTT declarations by name, through [AnttNamesIndex]. */
abstract class AnttGotoContributorBase(private val kind: String) : ChooseByNameContributorEx, GotoClassContributor {
    override fun processNames(processor: Processor<in String>, scope: GlobalSearchScope, filter: IdFilter?) {
        val project = scope.project ?: return
        if (DumbService.isDumb(project)) return
        FileBasedIndex.getInstance().processAllKeys(AnttNamesIndex.NAME, { key ->
            !key.startsWith(kind) || processor.process(key.substring(kind.length))
        }, scope, filter)
    }

    override fun processElementsWithName(name: String, processor: Processor<in NavigationItem>, parameters: FindSymbolParameters) {
        val project = parameters.project
        val manager = PsiManager.getInstance(project)
        for (virtual in AnttNamesIndex.files(project, kind + name, parameters.searchScope).sortedBy { it.path }) {
            val file = manager.findFile(virtual) as? AnttFile ?: continue
            for (element in PsiTreeUtil.findChildrenOfType(file, AnttDefinedName::class.java)) {
                if (element.name != name || !AnttNamesIndex.declares(element)) continue
                if (kind == AnttNamesIndex.TYPE && element.kind != "data" && element.kind != "record") continue
                if (!processor.process(element)) return
            }
        }
    }

    /** `std.List.Defs.map`, and `std.List.Defs.List.nil` for a constructor. */
    override fun getQualifiedName(item: NavigationItem): String? {
        val element = item as? AnttDefinedName ?: return null
        val module = AnttProjects.virtualFile(element)?.let(AnttProjects::moduleName)
        return listOfNotNull(module, element.owner?.name, element.name).joinToString(".")
    }

    override fun getQualifiedNameSeparator(): String = "."

    override fun getElementLanguage(): Language = AnttLanguage
}

/** Go to Class: data types and records. */
class AnttGotoClassContributor : AnttGotoContributorBase(AnttNamesIndex.TYPE) {
    override fun getElementKind(): String = "types"
}

/** Go to Symbol: every declared name. */
class AnttGotoSymbolContributor : AnttGotoContributorBase(AnttNamesIndex.ANY)
