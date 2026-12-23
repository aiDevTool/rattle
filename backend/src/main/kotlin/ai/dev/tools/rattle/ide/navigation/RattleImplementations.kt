package ai.dev.tools.rattle.ide.navigation

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtMembers
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.resolve.RtImpls
import ai.dev.tools.rattle.resolve.RtResolveContext
import com.intellij.codeInsight.CodeInsightActionHandler
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.NavigatablePsiElement
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.Processor

object RattleHierarchy {
    /** What Go to Implementation shows: a trait's impls, or the members of impls that stand for a trait's member. */
    fun implementations(element: PsiElement): List<PsiElement> = when {
        element is RtTraitItem -> RtImpls.ofTrait(element)
        element is RtNamedElement && (element.parent as? RtMembers)?.parent is RtTraitItem -> RtImpls.implementations(element)
        else -> emptyList()
    }

    /** What Go to Super shows: the trait of an impl, or the trait's member that an impl's member stands for. */
    fun superOf(element: PsiElement): PsiElement? = when {
        element is RtImplItem -> RtImpls.traitOf(element, RtResolveContext())
        element is RtNamedElement -> RtImpls.superMember(element)
        else -> null
    }
}

class RattleImplementationSearch : QueryExecutorBase<PsiElement, DefinitionsScopedSearch.SearchParameters>(true) {
    override fun processQuery(parameters: DefinitionsScopedSearch.SearchParameters, consumer: Processor<in PsiElement>) {
        for (found in RattleHierarchy.implementations(parameters.element)) {
            if (!consumer.process(found)) return
        }
    }
}

/** Go to Super Method: from an impl's member to its trait's, and from an impl to its trait. */
class RattleGotoSuperHandler : CodeInsightActionHandler {
    override fun invoke(project: Project, editor: Editor, file: PsiFile) {
        (target(file, editor.caretModel.offset) as? NavigatablePsiElement)?.navigate(true)
    }

    override fun startInWriteAction(): Boolean = false

    companion object {
        fun target(file: PsiFile, offset: Int): PsiElement? {
            var element = file.findElementAt(offset) ?: return null
            while (true) {
                val holder = PsiTreeUtil.getParentOfType(element, RtNamedElement::class.java, RtImplItem::class.java) ?: return null
                if (holder is RtImplItem || (holder.parent as? RtMembers)?.parent is RtImplItem) return RattleHierarchy.superOf(holder)
                element = holder
            }
        }
    }
}

/** The arrows in the gutter between a trait and its impls. */
class RattleLineMarkerProvider : RelatedItemLineMarkerProvider() {
    override fun getName(): String = RattleBundle.message("implementations.rattle.traits.and.impls")

    override fun collectNavigationMarkers(element: PsiElement, result: MutableCollection<in RelatedItemLineMarkerInfo<*>>) {
        // A marker belongs to a leaf: here, a declaration's name.
        if (element.node.elementType !== RtTokens.IDENTIFIER) return
        val declaration = element.parent as? RtNamedElement ?: return
        if (declaration.nameIdentifier !== element) return
        val holder = (declaration.parent as? RtMembers)?.parent
        when {
            declaration is RtTraitItem || holder is RtTraitItem -> {
                val found = RattleHierarchy.implementations(declaration)
                if (found.isEmpty()) return
                val what = if (declaration is RtTraitItem) RattleBundle.message("implementations.has.impls") else RattleBundle.message("implementations.is.implemented")
                result += NavigationGutterIconBuilder.create(AllIcons.Gutter.ImplementedMethod)
                    .setTargets(found).setTooltipText(what).setPopupTitle(RattleBundle.message("implementations.impls.of", declaration.name)).createLineMarkerInfo(element)
            }
            holder is RtImplItem -> {
                val above = RattleHierarchy.superOf(declaration) ?: return
                val trait = ((above.parent as? RtMembers)?.parent as? RtTraitItem)?.name.orEmpty()
                result += NavigationGutterIconBuilder.create(AllIcons.Gutter.ImplementingMethod)
                    .setTargets(listOf(above)).setTooltipText(RattleBundle.message("implementations.implements.a.member.of", trait)).createLineMarkerInfo(element)
            }
        }
    }
}
