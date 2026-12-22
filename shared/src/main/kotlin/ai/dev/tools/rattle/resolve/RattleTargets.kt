package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.index.RtNamesIndex
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import com.intellij.codeInsight.TargetElementEvaluatorEx2
import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.UsageSearchContext
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.Processor

class RattleTargetElementEvaluator : TargetElementEvaluatorEx2() {
    /**
     * The `x` of the pattern `Point { x }` is the field and a new variable at once. With the caret on it,
     * an action such as Rename is about the variable: the field has its own place to be renamed at.
     */
    override fun getElementByReference(reference: PsiReference, flags: Int): PsiElement? {
        if (reference is RtPatternFieldReference && reference.isShorthand) {
            return PsiTreeUtil.getChildOfType(reference.element, RtBindingPat::class.java)?.takeIf { it.isDeclaration }
        }
        return null
    }
}

/**
 * A type's usages include the `Self` of its impls, and a trait's the `Self` of its own text. The word
 * `Self` is in almost every file, so it is looked for only in the files that have such an impl.
 */
class RattleSelfReferencesSearch : QueryExecutorBase<PsiReference, ReferencesSearch.SearchParameters>(true) {
    override fun processQuery(parameters: ReferencesSearch.SearchParameters, consumer: Processor<in PsiReference>) {
        val element = parameters.elementToSearch
        if (element !is RtStructItem && element !is RtEnumItem && element !is RtTraitItem) return
        val name = (element as RtNamedElement).name ?: return
        val project = element.project
        val files = HashSet(listOfNotNull(element.containingFile?.virtualFile))
        if (element !is RtTraitItem) files += RtNamesIndex.files(project, RtNamesIndex.IMPL + name)
        val scope = parameters.effectiveSearchScope.intersectWith(GlobalSearchScope.filesScope(project, files))
        parameters.optimizer.searchWord("Self", scope, UsageSearchContext.IN_CODE, true, element)
    }
}
