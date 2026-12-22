package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtConstant
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtNamedField
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtSelfParameter
import ai.dev.tools.rattle.psi.RtStaticItem
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTypeAlias
import ai.dev.tools.rattle.psi.RtValueParameter
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil

/**
 * Which struct, enum, trait or type parameter an expression's type is, and the fields and methods that the
 * code names through it. [RtTyping] finds the types themselves.
 */
object RtInference {
    fun typeOf(expression: PsiElement?, context: RtResolveContext): PsiElement? {
        expression ?: return null
        return RtTyping.declarationOf(RtTyping.typeOf(expression, context))
    }

    private fun firstExpression(element: PsiElement): PsiElement? =
        element.node.getChildren(RtElementTypes.EXPRESSIONS).firstOrNull()?.psi

    /** The fields with names of a struct or a variant, through an alias. */
    fun namedFields(declaration: PsiElement?, context: RtResolveContext): List<RtNamedElement> = when (declaration) {
        is RtStructItem -> declaration.namedFields
        is RtEnumVariant -> declaration.namedFields
        is RtTypeAlias -> context.guarded(declaration, emptyList()) {
            namedFields(RtTypes.declaration(declaration.typeElement, context), context)
        }
        else -> emptyList()
    }

    /** The field that `value.name` names. */
    fun field(expression: PsiElement, context: RtResolveContext): List<PsiElement> =
        listOfNotNull(RtTyping.fieldOf(expression, context)?.element)

    /** The method that `value.name(..)` calls. */
    fun method(expression: PsiElement, context: RtResolveContext): List<PsiElement> {
        val found = RtTyping.methodOf(expression, context).map { it.element }.distinct()
        if (found.isNotEmpty()) return found
        // The type's arguments may fit no impl that is seen, and its name alone may still find the method.
        val name = expression.node.findChildByType(RtTokens.IDENTIFIER)?.text?.removePrefix("r#") ?: return emptyList()
        val type = typeOf(firstExpression(expression), context) ?: return emptyList()
        return RtContainers.members(type, name, RtNamespace.VALUES_ONLY, context).filterIsInstance<RtFunction>()
    }

    /** The struct or the variant of a literal `S { .. }` or a pattern `S { .. }`. */
    private fun structOf(owner: PsiElement?, context: RtResolveContext): PsiElement? {
        val path = owner?.let { PsiTreeUtil.getChildOfType(it, RtPath::class.java) } ?: return null
        val target = RtPathResolver.resolve(path, context).firstOrNull()
        return if (target is ai.dev.tools.rattle.psi.RtImplItem) RtTypes.declaration(target.selfType, context) else target
    }

    /** The field that a part of a struct's literal gives a value to. */
    fun fieldOfLiteral(field: PsiElement, context: RtResolveContext): List<PsiElement> {
        val name = field.node.findChildByType(RtTokens.IDENTIFIER)?.text?.removePrefix("r#") ?: return emptyList()
        return namedFields(structOf(field.parent?.parent, context), context).filter { it.name == name }
    }

    /** The field that a part of a struct's pattern takes apart. */
    fun fieldOfPattern(field: PsiElement, context: RtResolveContext): List<PsiElement> {
        val name = fieldPatternName(field)?.text?.removePrefix("r#") ?: return emptyList()
        return namedFields(structOf(field.parent, context), context).filter { it.name == name }
    }

    /** The token of the field's name in `x: pattern`, or in `x`, `ref x` and `mut x`. */
    fun fieldPatternName(field: PsiElement): PsiElement? =
        field.node.findChildByType(RtTokens.IDENTIFIER)?.psi
            ?: PsiTreeUtil.getChildOfType(field, RtBindingPat::class.java)?.takeIf { it.isFieldShorthand }?.nameIdentifier
}
