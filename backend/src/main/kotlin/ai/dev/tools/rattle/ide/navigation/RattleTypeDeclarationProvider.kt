package ai.dev.tools.rattle.ide.navigation

import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtConstant
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtNamedField
import ai.dev.tools.rattle.psi.RtStaticItem
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtSelfParameter
import ai.dev.tools.rattle.psi.RtValueParameter
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.resolve.RtTypes
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.codeInsight.navigation.actions.TypeDeclarationProvider
import com.intellij.psi.PsiElement

/** Go to Type Declaration: from a variable, a parameter, a field, a constant or a function to its type. */
class RattleTypeDeclarationProvider : TypeDeclarationProvider {
    override fun getSymbolTypeDeclarations(symbol: PsiElement): Array<PsiElement>? = typeOf(symbol)?.let { arrayOf(it) }

    companion object {
        private fun written(holder: PsiElement?): PsiElement? = holder?.node?.getChildren(RtElementTypes.TYPES)?.firstOrNull()?.psi

        fun typeOf(symbol: PsiElement): PsiElement? {
            // A type that is written leads to what it names, which may be an alias.
            val written = when (symbol) {
                is RtBindingPat -> symbol.parent?.takeIf {
                    it is RtValueParameter || it.node.elementType === RtElementTypes.LET_STMT
                }?.let(::written)
                is RtNamedField -> symbol.typeElement
                is RtConstant, is RtStaticItem -> written(symbol)
                is RtFunction -> written(symbol.returnType)
                else -> null
            }
            written?.let { RtTypes.declaration(it, RtResolveContext()) }?.let { return it }
            return when (symbol) {
                is RtEnumVariant -> symbol.enum
                is RtBindingPat, is RtNamedField, is RtConstant, is RtStaticItem, is RtFunction, is RtSelfParameter ->
                    RtTyping.declarationOf(RtTyping.typeOfDeclaration(symbol))
                else -> null
            }
        }
    }
}
