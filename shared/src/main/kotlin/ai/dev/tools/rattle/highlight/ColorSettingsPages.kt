package ai.dev.tools.rattle.highlight

import ai.dev.tools.rattle.antt.highlight.AnttColors
import ai.dev.tools.rattle.antt.highlight.AnttSyntaxHighlighter
import ai.dev.tools.rattle.lang.RattleIcons
import ai.dev.tools.rattle.lang.RattleSharedBundle
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import javax.swing.Icon

class RattleColorSettingsPage : ColorSettingsPage {
    override fun getDisplayName(): String = "Rattle"

    override fun getIcon(): Icon = RattleIcons.RATTLE_FILE

    override fun getHighlighter(): SyntaxHighlighter = RattleSyntaxHighlighter()

    override fun getAttributeDescriptors(): Array<AttributesDescriptor> = DESCRIPTORS

    override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY

    override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey> = TAGS

    override fun getDemoText(): String = javaClass.getResource("/colors/demo.rt")!!.readText()

    companion object {
        private val DESCRIPTORS = arrayOf(
            AttributesDescriptor(RattleSharedBundle.message("colors.keywords.keyword"), RtColors.KEYWORD),
            AttributesDescriptor(RattleSharedBundle.message("colors.keywords.contract.keyword"), RtColors.CONTRACT_KEYWORD),
            AttributesDescriptor(RattleSharedBundle.message("colors.keywords.reserved.word"), RtColors.RESERVED_KEYWORD),
            AttributesDescriptor(RattleSharedBundle.message("colors.keywords.self"), RtColors.SELF),
            AttributesDescriptor(RattleSharedBundle.message("colors.keywords.unsafe"), RtColors.UNSAFE),
            AttributesDescriptor(RattleSharedBundle.message("colors.identifiers.default"), RtColors.IDENTIFIER),
            AttributesDescriptor(RattleSharedBundle.message("colors.identifiers.parameter"), RtColors.PARAMETER),
            AttributesDescriptor(RattleSharedBundle.message("colors.identifiers.mutable.binding"), RtColors.MUTABLE_BINDING),
            AttributesDescriptor(RattleSharedBundle.message("colors.identifiers.field"), RtColors.FIELD),
            AttributesDescriptor(RattleSharedBundle.message("colors.identifiers.ghost.field.ghost.member.or.clause"), RtColors.GHOST_NAME),
            AttributesDescriptor(RattleSharedBundle.message("colors.identifiers.constant"), RtColors.CONSTANT),
            AttributesDescriptor(RattleSharedBundle.message("colors.identifiers.static"), RtColors.STATIC),
            AttributesDescriptor(RattleSharedBundle.message("colors.identifiers.module"), RtColors.MODULE),
            AttributesDescriptor(RattleSharedBundle.message("colors.identifiers.lifetime"), RtColors.LIFETIME),
            AttributesDescriptor(RattleSharedBundle.message("colors.identifiers.label"), RtColors.LABEL),
            AttributesDescriptor(RattleSharedBundle.message("colors.functions.function.declaration"), RtColors.FUNCTION_DECLARATION),
            AttributesDescriptor(RattleSharedBundle.message("colors.functions.function.call"), RtColors.FUNCTION_CALL),
            AttributesDescriptor(RattleSharedBundle.message("colors.functions.method.call"), RtColors.METHOD_CALL),
            AttributesDescriptor(RattleSharedBundle.message("colors.functions.macro"), RtColors.MACRO),
            AttributesDescriptor(RattleSharedBundle.message("colors.types.struct"), RtColors.STRUCT),
            AttributesDescriptor(RattleSharedBundle.message("colors.types.enum"), RtColors.ENUM),
            AttributesDescriptor(RattleSharedBundle.message("colors.types.enum.variant"), RtColors.ENUM_VARIANT),
            AttributesDescriptor(RattleSharedBundle.message("colors.types.trait"), RtColors.TRAIT),
            AttributesDescriptor(RattleSharedBundle.message("colors.types.type.alias"), RtColors.TYPE_ALIAS),
            AttributesDescriptor(RattleSharedBundle.message("colors.types.type.parameter"), RtColors.TYPE_PARAMETER),
            AttributesDescriptor(RattleSharedBundle.message("colors.types.primitive.type"), RtColors.PRIMITIVE_TYPE),
            AttributesDescriptor(RattleSharedBundle.message("colors.types.type.reference"), RtColors.TYPE),
            AttributesDescriptor(RattleSharedBundle.message("colors.attributes.attribute"), RtColors.ATTRIBUTE),
            AttributesDescriptor(RattleSharedBundle.message("colors.attributes.contract.attribute"), RtColors.CONTRACT_ATTRIBUTE),
            AttributesDescriptor(RattleSharedBundle.message("colors.literals.number"), RtColors.NUMBER),
            AttributesDescriptor(RattleSharedBundle.message("colors.literals.string"), RtColors.STRING),
            AttributesDescriptor(RattleSharedBundle.message("colors.literals.character"), RtColors.CHAR),
            AttributesDescriptor(RattleSharedBundle.message("colors.comments.line.comment"), RtColors.LINE_COMMENT),
            AttributesDescriptor(RattleSharedBundle.message("colors.comments.block.comment"), RtColors.BLOCK_COMMENT),
            AttributesDescriptor(RattleSharedBundle.message("colors.comments.documentation"), RtColors.DOC_COMMENT),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.and.operators.operator"), RtColors.OPERATOR),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.and.operators.parentheses"), RtColors.PARENTHESES),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.and.operators.brackets"), RtColors.BRACKETS),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.and.operators.braces"), RtColors.BRACES),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.and.operators.comma"), RtColors.COMMA),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.and.operators.semicolon"), RtColors.SEMICOLON),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.and.operators.dot"), RtColors.DOT),
            AttributesDescriptor(RattleSharedBundle.message("colors.bad.character"), RtColors.BAD_CHARACTER),
        )

        private val TAGS = mapOf(
            "fd" to RtColors.FUNCTION_DECLARATION,
            "fc" to RtColors.FUNCTION_CALL,
            "mc" to RtColors.METHOD_CALL,
            "m" to RtColors.MACRO,
            "s" to RtColors.STRUCT,
            "e" to RtColors.ENUM,
            "v" to RtColors.ENUM_VARIANT,
            "t" to RtColors.TRAIT,
            "ta" to RtColors.TYPE_ALIAS,
            "tp" to RtColors.TYPE_PARAMETER,
            "p" to RtColors.PRIMITIVE_TYPE,
            "ty" to RtColors.TYPE,
            "f" to RtColors.FIELD,
            "g" to RtColors.GHOST_NAME,
            "pa" to RtColors.PARAMETER,
            "mb" to RtColors.MUTABLE_BINDING,
            "c" to RtColors.CONSTANT,
            "st" to RtColors.STATIC,
            "mo" to RtColors.MODULE,
            "l" to RtColors.LABEL,
            "a" to RtColors.ATTRIBUTE,
            "ca" to RtColors.CONTRACT_ATTRIBUTE,
            "k" to RtColors.KEYWORD,
            "ck" to RtColors.CONTRACT_KEYWORD,
        )
    }
}

class AnttColorSettingsPage : ColorSettingsPage {
    override fun getDisplayName(): String = "AnTT"

    override fun getIcon(): Icon = RattleIcons.ANTT_FILE

    override fun getHighlighter(): SyntaxHighlighter = AnttSyntaxHighlighter()

    override fun getAttributeDescriptors(): Array<AttributesDescriptor> = DESCRIPTORS

    override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY

    override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey> = TAGS

    override fun getDemoText(): String = javaClass.getResource("/colors/demo.antt")!!.readText()

    companion object {
        private val DESCRIPTORS = arrayOf(
            AttributesDescriptor(RattleSharedBundle.message("colors.keyword"), AnttColors.KEYWORD),
            AttributesDescriptor(RattleSharedBundle.message("colors.sign"), AnttColors.SIGN),
            AttributesDescriptor(RattleSharedBundle.message("colors.sort"), AnttColors.SORT),
            AttributesDescriptor(RattleSharedBundle.message("colors.names.default"), AnttColors.NAME),
            AttributesDescriptor(RattleSharedBundle.message("colors.names.declaration"), AnttColors.DECLARATION),
            AttributesDescriptor(RattleSharedBundle.message("colors.names.type"), AnttColors.TYPE_NAME),
            AttributesDescriptor(RattleSharedBundle.message("colors.names.operator"), AnttColors.OPERATOR),
            AttributesDescriptor(RattleSharedBundle.message("colors.names.module"), AnttColors.MODULE),
            AttributesDescriptor(RattleSharedBundle.message("colors.names.field"), AnttColors.FIELD),
            AttributesDescriptor(RattleSharedBundle.message("colors.names.bound.variable"), AnttColors.BINDER),
            AttributesDescriptor(RattleSharedBundle.message("colors.hole"), AnttColors.HOLE),
            AttributesDescriptor(RattleSharedBundle.message("colors.literals.numeral"), AnttColors.NUMERAL),
            AttributesDescriptor(RattleSharedBundle.message("colors.literals.text"), AnttColors.TEXT),
            AttributesDescriptor(RattleSharedBundle.message("colors.comments.line.comment"), AnttColors.LINE_COMMENT),
            AttributesDescriptor(RattleSharedBundle.message("colors.comments.block.comment"), AnttColors.BLOCK_COMMENT),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.parentheses"), AnttColors.PARENTHESES),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.braces"), AnttColors.BRACES),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.brackets"), AnttColors.BRACKETS),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.comma"), AnttColors.COMMA),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.semicolon"), AnttColors.SEMICOLON),
            AttributesDescriptor(RattleSharedBundle.message("colors.braces.dot"), AnttColors.DOT),
            AttributesDescriptor(RattleSharedBundle.message("colors.bad.character"), AnttColors.BAD_CHARACTER),
        )

        private val TAGS = mapOf(
            "d" to AnttColors.DECLARATION,
            "t" to AnttColors.TYPE_NAME,
            "o" to AnttColors.OPERATOR,
            "m" to AnttColors.MODULE,
            "f" to AnttColors.FIELD,
            "b" to AnttColors.BINDER,
        )
    }
}
