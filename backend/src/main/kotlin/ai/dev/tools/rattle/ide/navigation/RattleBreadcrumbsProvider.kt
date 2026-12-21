package ai.dev.tools.rattle.ide.navigation

import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtMacroCall
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtUseItem
import com.intellij.lang.Language
import com.intellij.psi.PsiElement
import com.intellij.ui.breadcrumbs.BreadcrumbsProvider

/** The items around the caret: `mod tests › impl Stack<T> › pop()`. */
class RattleBreadcrumbsProvider : BreadcrumbsProvider {
    override fun getLanguages(): Array<Language> = arrayOf(RattleLanguage)

    override fun acceptElement(element: PsiElement): Boolean =
        element is RtItem && element !is RtUseItem && element !is RtMacroCall &&
            (element is RtImplItem || (element as? RtNamedElement)?.name != null)

    override fun getElementInfo(element: PsiElement): String = when (element) {
        is RtImplItem -> element.presentableText
        is RtFunction -> "${element.name}()"
        is RtNamedElement -> element.name.orEmpty()
        else -> ""
    }
}
