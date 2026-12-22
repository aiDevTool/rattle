package ai.dev.tools.rattle.ide.navigation

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.resolve.RtProofs
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.icons.AllIcons
import com.intellij.psi.PsiElement

/** The arrow in the gutter from a function to what its crate's `proofs` say of it. */
class RattleProofLineMarkerProvider : RelatedItemLineMarkerProvider() {
    override fun getName(): String = "Rattle functions and their proofs"

    override fun collectNavigationMarkers(element: PsiElement, result: MutableCollection<in RelatedItemLineMarkerInfo<*>>) {
        if (element.node.elementType !== RtTokens.IDENTIFIER) return
        val function = element.parent as? RtFunction ?: return
        if (function.nameIdentifier !== element) return
        val proofs = RtProofs.of(function)
        if (proofs.isEmpty()) return
        result += NavigationGutterIconBuilder.create(AllIcons.Gutter.ImplementedMethod)
            .setTargets(proofs).setTooltipText(RattleProofMarkers.tooltip(proofs))
            .setPopupTitle("Proofs of ${function.name}").createLineMarkerInfo(element)
    }
}

/** The arrow in the gutter from a definition of a crate's `proofs` to the function that it answers for. */
class AnttProofLineMarkerProvider : RelatedItemLineMarkerProvider() {
    override fun getName(): String = "AnTT proofs and their functions"

    override fun collectNavigationMarkers(element: PsiElement, result: MutableCollection<in RelatedItemLineMarkerInfo<*>>) {
        if (element.node.elementType !== AnttTokens.NAME) return
        val name = element.parent as? AnttDefinedName ?: return
        val functions = RtProofs.functions(name)
        if (functions.isEmpty()) return
        result += NavigationGutterIconBuilder.create(AllIcons.Gutter.ImplementingMethod)
            .setTargets(functions).setTooltipText("Is about the function '${functions.first().name}'")
            .setPopupTitle("Functions of ${name.name}").createLineMarkerInfo(element)
    }
}

object RattleProofMarkers {
    fun tooltip(proofs: List<AnttDefinedName>): String =
        if (proofs.size == 1) "Has a proof: '${proofs[0].name}'" else "Has ${proofs.size} proofs"
}
