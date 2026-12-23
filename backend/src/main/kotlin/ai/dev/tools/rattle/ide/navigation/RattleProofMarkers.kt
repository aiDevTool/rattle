package ai.dev.tools.rattle.ide.navigation

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttNameRef
import ai.dev.tools.rattle.ide.RattleBundle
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
    override fun getName(): String = RattleBundle.message("proof.markers.rattle.functions.and.their.proofs")

    override fun collectNavigationMarkers(element: PsiElement, result: MutableCollection<in RelatedItemLineMarkerInfo<*>>) {
        val type = element.node.elementType
        if (type === RtTokens.FOR || type === RtTokens.WHILE || type === RtTokens.LOOP) {
            val loop = element.parent
            if (!RtProofs.isLoop(loop)) return
            val fields = RtProofs.invariants(loop)
            if (fields.isEmpty()) return
            result += NavigationGutterIconBuilder.create(AllIcons.Gutter.ImplementedMethod)
                .setTargets(fields).setTooltipText(RattleBundle.message("proof.markers.has.an.invariant", fields.first().referenceName))
                .setPopupTitle(RattleBundle.message("proof.markers.invariants.of.the.loop")).createLineMarkerInfo(element)
            return
        }
        if (type !== RtTokens.IDENTIFIER) return
        val function = element.parent as? RtFunction ?: return
        if (function.nameIdentifier !== element) return
        val proofs = RtProofs.of(function)
        if (proofs.isEmpty()) return
        result += NavigationGutterIconBuilder.create(AllIcons.Gutter.ImplementedMethod)
            .setTargets(proofs).setTooltipText(RattleProofMarkers.tooltip(proofs))
            .setPopupTitle(RattleBundle.message("proof.markers.proofs.of", function.name)).createLineMarkerInfo(element)
    }
}

/** The arrow in the gutter from a definition of a crate's `proofs` to the function that it answers for. */
class AnttProofLineMarkerProvider : RelatedItemLineMarkerProvider() {
    override fun getName(): String = RattleBundle.message("proof.markers.antt.proofs.and.their.functions")

    override fun collectNavigationMarkers(element: PsiElement, result: MutableCollection<in RelatedItemLineMarkerInfo<*>>) {
        if (element.node.elementType !== AnttTokens.NAME) return
        val field = element.parent as? AnttNameRef
        if (field != null) {
            val loops = RtProofs.loopTargets(field)
            if (loops.isEmpty()) return
            result += NavigationGutterIconBuilder.create(AllIcons.Gutter.ImplementingMethod)
                .setTargets(loops).setTooltipText(RattleProofMarkers.loopTooltip(field.referenceName)).createLineMarkerInfo(element)
            return
        }
        val name = element.parent as? AnttDefinedName ?: return
        val functions = RtProofs.functions(name)
        if (functions.isEmpty()) return
        result += NavigationGutterIconBuilder.create(AllIcons.Gutter.ImplementingMethod)
            .setTargets(functions).setTooltipText(RattleBundle.message("proof.markers.is.about.the.function", functions.first().name))
            .setPopupTitle(RattleBundle.message("proof.markers.functions.of", name.name)).createLineMarkerInfo(element)
    }
}

object RattleProofMarkers {
    /** What a field `loop-NAME..` of a proof's record says of its loop. */
    fun loopTooltip(field: String): String = when (field.removePrefix("loop-").substringAfter('-', "")) {
        "" -> RattleBundle.message("proof.markers.is.the.invariant.of.a.loop")
        "measure" -> RattleBundle.message("proof.markers.is.the.measure.of.a.loop")
        else -> RattleBundle.message("proof.markers.is.about.a.loop")
    }

    fun tooltip(proofs: List<AnttDefinedName>): String =
        if (proofs.size == 1) RattleBundle.message("proof.markers.has.a.proof", proofs[0].name) else RattleBundle.message("proof.markers.has.proofs", proofs.size)
}
