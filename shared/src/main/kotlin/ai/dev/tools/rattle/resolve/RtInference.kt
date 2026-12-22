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
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil

/**
 * Which struct, enum, trait or type parameter an expression's type is, where the code says so plainly: a
 * parameter's or a variable's written type, a struct's literal, a call's result, a field. It follows no
 * generic argument, so the type of `v.pop()` for a `Vec<Point>` is unknown here.
 */
object RtInference {
    fun typeOf(expression: PsiElement?, context: RtResolveContext): PsiElement? {
        expression ?: return null
        return context.guarded("type" to expression, null) { compute(expression, context) }
    }

    private fun firstExpression(element: PsiElement): PsiElement? =
        element.node.getChildren(RtElementTypes.EXPRESSIONS).firstOrNull()?.psi

    private fun typeElement(element: PsiElement): PsiElement? = element.node.getChildren(RtElementTypes.TYPES).firstOrNull()?.psi

    private fun compute(expression: PsiElement, context: RtResolveContext): PsiElement? {
        when (expression.node.elementType) {
            RtElementTypes.PAREN_EXPR, RtElementTypes.REF_EXPR -> return typeOf(firstExpression(expression), context)
            RtElementTypes.UNARY_EXPR -> return typeOf(firstExpression(expression), context)
            RtElementTypes.CAST_EXPR -> return RtTypes.declaration(typeElement(expression), context)
            RtElementTypes.PATH_EXPR, RtElementTypes.STRUCT_LITERAL -> {
                val path = PsiTreeUtil.getChildOfType(expression, RtPath::class.java) ?: return null
                return ofValue(RtPathResolver.resolve(path, context).firstOrNull(), context)
            }
            RtElementTypes.CALL_EXPR -> {
                val callee = firstExpression(expression) ?: return null
                if (callee.node.elementType !== RtElementTypes.PATH_EXPR) return null
                val path = PsiTreeUtil.getChildOfType(callee, RtPath::class.java) ?: return null
                return when (val target = RtPathResolver.resolve(path, context).firstOrNull()) {
                    is RtFunction -> result(target, context)
                    else -> ofValue(target, context)
                }
            }
            RtElementTypes.METHOD_CALL_EXPR ->
                return (method(expression, context).firstOrNull() as? RtFunction)?.let { result(it, context) }
            RtElementTypes.FIELD_EXPR ->
                return (field(expression, context).firstOrNull() as? RtNamedField)?.let { RtTypes.declaration(it.typeElement, context) }
            else -> return null
        }
    }

    private fun result(function: RtFunction, context: RtResolveContext): PsiElement? =
        function.returnType?.let { RtTypes.declaration(typeElement(it), context) }

    /** The type of what a path names as a value. */
    private fun ofValue(target: PsiElement?, context: RtResolveContext): PsiElement? = when (target) {
        is RtBindingPat -> ofBinding(target, context)
        is RtSelfParameter -> target.typeElement?.let { RtTypes.declaration(it, context) } ?: RtPathResolver.selfType(target, context)
        is RtConstant, is RtStaticItem -> RtTypes.declaration(typeElement(target), context)
        is RtStructItem -> target
        is RtEnumVariant -> target.enum
        is RtTypeAlias -> RtTypes.declaration(target.typeElement, context)
        else -> null
    }

    private fun ofBinding(binding: RtBindingPat, context: RtResolveContext): PsiElement? = context.guarded("type" to binding, null) {
        val parent = binding.parent ?: return@guarded null
        when (parent.node.elementType) {
            RtElementTypes.VALUE_PARAMETER -> RtTypes.declaration((parent as RtValueParameter).typeElement, context)
            RtElementTypes.LET_STMT, RtElementTypes.LET_EXPR -> {
                val written = typeElement(parent)
                if (written != null) RtTypes.declaration(written, context) else typeOf(firstExpression(parent), context)
            }
            RtElementTypes.FIELD_PAT -> {
                // `Point { x }` and `Point { x: a }`: the field's type.
                (fieldOfPattern(parent, context).firstOrNull() as? RtNamedField)?.let { RtTypes.declaration(it.typeElement, context) }
            }
            RtElementTypes.MATCH_ARM -> {
                val match = parent.parent?.parent ?: return@guarded null
                typeOf(firstExpression(match), context)
            }
            else -> null
        }
    }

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
    fun field(expression: PsiElement, context: RtResolveContext): List<PsiElement> {
        val name = expression.node.findChildByType(RtTokens.IDENTIFIER)?.text?.removePrefix("r#") ?: return emptyList()
        val type = typeOf(firstExpression(expression), context) ?: return emptyList()
        return namedFields(type, context).filter { it.name == name }
    }

    /** The method that `value.name(..)` calls. */
    fun method(expression: PsiElement, context: RtResolveContext): List<PsiElement> {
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
