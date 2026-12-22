package ai.dev.tools.rattle.ide.navigation

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.resolve.AnttModules
import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement

/** Go to Declaration on the name of a `mod B` line opens the file of the module `B`. */
class AnttModuleLineGotoHandler : GotoDeclarationHandler {
    override fun getGotoDeclarationTargets(sourceElement: PsiElement?, offset: Int, editor: Editor?): Array<PsiElement>? {
        val name = sourceElement?.parent as? AnttDefinedName ?: return null
        return AnttModules.fileOf(name)?.let { arrayOf(it) }
    }
}
