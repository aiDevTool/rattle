package ai.dev.tools.rattle.ide.annotator

import ai.dev.tools.rattle.highlight.RtColors
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtAttribute
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtClause
import ai.dev.tools.rattle.psi.RtConstParameter
import ai.dev.tools.rattle.psi.RtConstant
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtGhostField
import ai.dev.tools.rattle.psi.RtGhostItem
import ai.dev.tools.rattle.psi.RtLabelDecl
import ai.dev.tools.rattle.psi.RtMacroRules
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtNamedField
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtStaticItem
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtTypeAlias
import ai.dev.tools.rattle.psi.RtTypeParameter
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType

/**
 * Colors what the tokens alone can't tell: the names that items declare, calls, macros, attributes, types,
 * and the words that are keywords in one place each, such as `pin`.
 *
 * It goes by the tree and by how names are written. It resolves nothing, so it also works while indexes
 * are being built.
 */
class RattleHighlightingAnnotator : Annotator, DumbAware {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        val node = element.node ?: return
        val type = node.elementType
        if (node.firstChildNode == null) {
            leafColor(element, type)?.let { color(holder, element, it) }
            return
        }
        when (element) {
            is RtNamedElement -> {
                val key = declarationColor(element)
                val name = element.nameIdentifier
                if (key != null && name != null) color(holder, name, key)
            }
            is RtAttribute -> attribute(element, holder)
            is RtPath -> path(element, holder)
        }
        when (type) {
            RtElementTypes.MACRO_EXPR, RtElementTypes.MACRO_CALL, RtElementTypes.MACRO_TYPE, RtElementTypes.MACRO_PAT -> {
                node.findChildByType(RtTokens.BANG)?.psi?.let { color(holder, it, RtColors.MACRO) }
            }
            RtElementTypes.MACRO_RULES -> node.findChildByType(RtTokens.BANG)?.psi?.let { color(holder, it, RtColors.KEYWORD) }
            RtElementTypes.PROVE_EXPR -> {
                node.findChildByType(RtTokens.IDENTIFIER)?.psi?.let { color(holder, it, RtColors.CONTRACT_KEYWORD) }
                node.findChildByType(RtTokens.BANG)?.psi?.let { color(holder, it, RtColors.CONTRACT_KEYWORD) }
            }
            RtElementTypes.METHOD_CALL_EXPR ->
                node.findChildByType(RtTokens.IDENTIFIER)?.psi?.let { color(holder, it, RtColors.METHOD_CALL) }
            RtElementTypes.FIELD_EXPR, RtElementTypes.STRUCT_LITERAL_FIELD ->
                node.findChildByType(RtTokens.IDENTIFIER)?.psi?.let { color(holder, it, RtColors.FIELD) }
            RtElementTypes.FIELD_PAT -> if (node.findChildByType(RtTokens.COLON) != null) {
                node.findChildByType(RtTokens.IDENTIFIER)?.psi?.let { color(holder, it, RtColors.FIELD) }
            }
            RtElementTypes.USE_TREE -> useTree(element, holder)
            RtElementTypes.BREAK_EXPR, RtElementTypes.CONTINUE_EXPR ->
                node.findChildByType(RtTokens.LIFETIME)?.psi?.let { color(holder, it, RtColors.LABEL) }
        }
    }

    private fun color(holder: AnnotationHolder, element: PsiElement, key: TextAttributesKey) {
        holder.newSilentAnnotation(HighlightSeverity.INFORMATION).range(element).textAttributes(key).create()
    }

    private fun leafColor(element: PsiElement, type: IElementType): TextAttributesKey? =
        if (RtTokens.PARSER_KEYWORDS.contains(type)) RtColors.KEYWORD else null

    private fun declarationColor(element: RtNamedElement): TextAttributesKey? = when (element) {
        is RtFunction -> RtColors.FUNCTION_DECLARATION
        is RtStructItem -> RtColors.STRUCT
        is RtEnumItem -> RtColors.ENUM
        is RtEnumVariant -> RtColors.ENUM_VARIANT
        is RtTraitItem -> RtColors.TRAIT
        is RtTypeAlias -> RtColors.TYPE_ALIAS
        is RtTypeParameter -> RtColors.TYPE_PARAMETER
        is RtConstant, is RtConstParameter -> RtColors.CONSTANT
        is RtStaticItem -> RtColors.STATIC
        is RtModItem, is RtModDecl -> RtColors.MODULE
        is RtNamedField -> RtColors.FIELD
        is RtGhostField, is RtGhostItem, is RtClause -> RtColors.GHOST_NAME
        is RtLabelDecl -> RtColors.LABEL
        is RtMacroRules -> RtColors.MACRO
        is RtBindingPat -> when {
            element.parent?.node?.elementType === RtElementTypes.VALUE_PARAMETER -> RtColors.PARAMETER
            element.isMutable -> RtColors.MUTABLE_BINDING
            else -> null
        }
        else -> null
    }

    private fun attribute(element: RtAttribute, holder: AnnotationHolder) {
        val key = if (element.attributeName in CONTRACT_ATTRIBUTES) RtColors.CONTRACT_ATTRIBUTE else RtColors.ATTRIBUTE
        val node = element.node
        val open = node.findChildByType(RtTokens.LBRACKET)
        if (open != null) {
            holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                .range(TextRange(node.startOffset, open.textRange.endOffset)).textAttributes(key).create()
        }
        node.findChildByType(RtTokens.RBRACKET)?.psi?.let { color(holder, it, key) }
        val meta = element.meta ?: return
        (meta.node.findChildByType(RtElementTypes.PATH) ?: meta.node.findChildByType(RtTokens.UNSAFE))?.psi
            ?.let { color(holder, it, key) }
    }

    private fun path(element: RtPath, holder: AnnotationHolder) {
        val name = element.referenceNameElement ?: return
        if (name.node.elementType !== RtTokens.IDENTIFIER) return
        val text = name.text
        val parent = element.parent ?: return
        val key = when (parent.node.elementType) {
            RtElementTypes.META -> return
            RtElementTypes.PATH -> if (text.first().isUpperCase()) typeColor(text) else RtColors.MODULE
            RtElementTypes.MACRO_EXPR, RtElementTypes.MACRO_CALL, RtElementTypes.MACRO_TYPE, RtElementTypes.MACRO_PAT -> RtColors.MACRO
            RtElementTypes.PATH_TYPE -> typeColor(text)
            RtElementTypes.TRAIT_REF -> RtColors.TRAIT
            RtElementTypes.STRUCT_LITERAL, RtElementTypes.STRUCT_PAT -> RtColors.STRUCT
            RtElementTypes.TUPLE_STRUCT_PAT -> if (element.qualifier != null) RtColors.ENUM_VARIANT else null
            RtElementTypes.PATH_EXPR -> when {
                parent.parent?.node?.elementType === RtElementTypes.CALL_EXPR && parent.parent.firstChild === parent ->
                    if (text.first().isUpperCase()) null else RtColors.FUNCTION_CALL
                isConstantName(text) -> RtColors.CONSTANT
                else -> null
            }
            RtElementTypes.PATH_PAT -> if (isConstantName(text)) RtColors.CONSTANT else null
            else -> null
        } ?: return
        color(holder, name, key)
    }

    /** A name of an import: a module if more follows it, and else by how it is written. */
    private fun useTree(element: PsiElement, holder: AnnotationHolder) {
        val name = element.node.findChildByType(RtTokens.IDENTIFIER)?.psi ?: return
        val text = name.text
        val key = when {
            isConstantName(text) -> RtColors.CONSTANT
            text.first().isUpperCase() -> typeColor(text)
            element.node.findChildByType(RtTokens.COLON_COLON) != null -> RtColors.MODULE
            else -> return
        }
        color(holder, name, key)
    }

    private fun typeColor(name: String): TextAttributesKey =
        if (name in PRIMITIVE_TYPES) RtColors.PRIMITIVE_TYPE else RtColors.TYPE

    private fun isConstantName(name: String): Boolean =
        name.length > 1 && name.any { it.isLetter() } && name.none { it.isLowerCase() }

    companion object {
        /** The attributes that state part of a contract. */
        val CONTRACT_ATTRIBUTES = setOf("total", "never_panics", "unconfined", "partial")

        val PRIMITIVE_TYPES = setOf(
            "bool", "char", "str", "u8", "u16", "u32", "u64", "u128", "usize", "i8", "i16", "i32", "i64", "i128",
            "isize", "f32", "f64",
        )
    }
}
