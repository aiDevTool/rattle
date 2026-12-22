package ai.dev.tools.rattle.ide.navigation

import ai.dev.tools.rattle.index.RtNamesIndex
import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtNamedField
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtTypeAlias
import ai.dev.tools.rattle.resolve.RtCrates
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

/** Finds declarations by name, through [RtNamesIndex]. */
abstract class RattleGotoContributorBase(private val kind: String) : ChooseByNameContributorEx, GotoClassContributor {
    protected abstract fun accepts(element: RtNamedElement): Boolean

    override fun processNames(processor: Processor<in String>, scope: GlobalSearchScope, filter: IdFilter?) {
        val project = scope.project ?: return
        if (DumbService.isDumb(project)) return
        FileBasedIndex.getInstance().processAllKeys(RtNamesIndex.NAME, { key ->
            !key.startsWith(kind) || processor.process(key.substring(kind.length))
        }, scope, filter)
    }

    override fun processElementsWithName(name: String, processor: Processor<in NavigationItem>, parameters: FindSymbolParameters) {
        val project = parameters.project
        val manager = PsiManager.getInstance(project)
        for (virtual in RtNamesIndex.files(project, kind + name, parameters.searchScope).sortedBy { it.path }) {
            val file = manager.findFile(virtual) as? RtFile ?: continue
            for (element in PsiTreeUtil.collectElementsOfType(file, RtNamedElement::class.java)) {
                if (element.name == name && accepts(element) && element is NavigationItem && !processor.process(element)) return
            }
        }
    }

    override fun getQualifiedName(item: NavigationItem): String? {
        val element = item as? RtNamedElement ?: return null
        val name = element.name ?: return null
        return RtCrates.modulePath(element)?.let { "$it::$name" } ?: name
    }

    override fun getQualifiedNameSeparator(): String = "::"

    override fun getElementLanguage(): Language = RattleLanguage
}

/** Go to Class: structs, enums, traits and type aliases. */
class RattleGotoClassContributor : RattleGotoContributorBase(RtNamesIndex.TYPE) {
    override fun accepts(element: RtNamedElement): Boolean =
        element is RtStructItem || element is RtEnumItem || element is RtTraitItem || element is RtTypeAlias

    override fun getElementKind(): String = "types"
}

/** Go to Symbol: every item, variant and field. */
class RattleGotoSymbolContributor : RattleGotoContributorBase(RtNamesIndex.ITEM) {
    override fun accepts(element: RtNamedElement): Boolean = element is RtItem || element is RtEnumVariant || element is RtNamedField
}
