package ai.dev.tools.rattle.ide.navigation

import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtConstant
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtNamedField
import ai.dev.tools.rattle.psi.RtStaticItem
import ai.dev.tools.rattle.psi.RtValueParameter
import ai.dev.tools.rattle.resolve.RtInference
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.resolve.RtTypes
import com.intellij.codeInsight.navigation.actions.TypeDeclarationProvider
import com.intellij.psi.PsiElement

/** Go to Type Declaration: from a variable, a parameter, a field, a constant or a function to its type. */
class RattleTypeDeclarationProvider : TypeDeclarationProvider {
    override fun getSymbolTypeDeclarations(symbol: PsiElement): Array<PsiElement>? = typeOf(symbol)?.let { arrayOf(it) }

    companion object {
        private fun written(holder: PsiElement?): PsiElement? = holder?.node?.getChildren(RtElementTypes.TYPES)?.firstOrNull()?.psi

        fun typeOf(symbol: PsiElement): PsiElement? {
            val context = RtResolveContext()
            return when (symbol) {
                is RtBindingPat -> {
                    val holder = symbol.parent
                    val type = written(holder)
                    when {
                        type != null && (holder is RtValueParameter || holder?.node?.elementType === RtElementTypes.LET_STMT) ->
                            RtTypes.declaration(type, context)
                        holder?.node?.elementType === RtElementTypes.LET_STMT ->
                            RtInference.typeOf(holder.node.getChildren(RtElementTypes.EXPRESSIONS).firstOrNull()?.psi, context)
                        else -> null
                    }
                }
                is RtNamedField -> RtTypes.declaration(symbol.typeElement, context)
                is RtConstant, is RtStaticItem -> RtTypes.declaration(written(symbol), context)
                is RtFunction -> RtTypes.declaration(written(symbol.returnType), context)
                is RtEnumVariant -> symbol.enum
                else -> null
            }
        }
    }
}
