package ai.dev.tools.rattle.highlight

import ai.dev.tools.rattle.antt.highlight.AnttColors
import ai.dev.tools.rattle.antt.highlight.AnttSyntaxHighlighter
import ai.dev.tools.rattle.lang.RattleIcons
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
            AttributesDescriptor("Keywords//Keyword", RtColors.KEYWORD),
            AttributesDescriptor("Keywords//Contract keyword", RtColors.CONTRACT_KEYWORD),
            AttributesDescriptor("Keywords//Reserved word", RtColors.RESERVED_KEYWORD),
            AttributesDescriptor("Keywords//self", RtColors.SELF),
            AttributesDescriptor("Keywords//unsafe", RtColors.UNSAFE),
            AttributesDescriptor("Identifiers//Default", RtColors.IDENTIFIER),
            AttributesDescriptor("Identifiers//Parameter", RtColors.PARAMETER),
            AttributesDescriptor("Identifiers//Mutable binding", RtColors.MUTABLE_BINDING),
            AttributesDescriptor("Identifiers//Field", RtColors.FIELD),
            AttributesDescriptor("Identifiers//Ghost field, ghost member or clause name", RtColors.GHOST_NAME),
            AttributesDescriptor("Identifiers//Constant", RtColors.CONSTANT),
            AttributesDescriptor("Identifiers//Static", RtColors.STATIC),
            AttributesDescriptor("Identifiers//Module", RtColors.MODULE),
            AttributesDescriptor("Identifiers//Lifetime", RtColors.LIFETIME),
            AttributesDescriptor("Identifiers//Label", RtColors.LABEL),
            AttributesDescriptor("Functions//Function declaration", RtColors.FUNCTION_DECLARATION),
            AttributesDescriptor("Functions//Function call", RtColors.FUNCTION_CALL),
            AttributesDescriptor("Functions//Method call", RtColors.METHOD_CALL),
            AttributesDescriptor("Functions//Macro", RtColors.MACRO),
            AttributesDescriptor("Types//Struct", RtColors.STRUCT),
            AttributesDescriptor("Types//Enum", RtColors.ENUM),
            AttributesDescriptor("Types//Enum variant", RtColors.ENUM_VARIANT),
            AttributesDescriptor("Types//Trait", RtColors.TRAIT),
            AttributesDescriptor("Types//Type alias", RtColors.TYPE_ALIAS),
            AttributesDescriptor("Types//Type parameter", RtColors.TYPE_PARAMETER),
            AttributesDescriptor("Types//Primitive type", RtColors.PRIMITIVE_TYPE),
            AttributesDescriptor("Types//Type reference", RtColors.TYPE),
            AttributesDescriptor("Attributes//Attribute", RtColors.ATTRIBUTE),
            AttributesDescriptor("Attributes//Contract attribute", RtColors.CONTRACT_ATTRIBUTE),
            AttributesDescriptor("Literals//Number", RtColors.NUMBER),
            AttributesDescriptor("Literals//String", RtColors.STRING),
            AttributesDescriptor("Literals//Character", RtColors.CHAR),
            AttributesDescriptor("Comments//Line comment", RtColors.LINE_COMMENT),
            AttributesDescriptor("Comments//Block comment", RtColors.BLOCK_COMMENT),
            AttributesDescriptor("Comments//Documentation", RtColors.DOC_COMMENT),
            AttributesDescriptor("Braces and Operators//Operator", RtColors.OPERATOR),
            AttributesDescriptor("Braces and Operators//Parentheses", RtColors.PARENTHESES),
            AttributesDescriptor("Braces and Operators//Brackets", RtColors.BRACKETS),
            AttributesDescriptor("Braces and Operators//Braces", RtColors.BRACES),
            AttributesDescriptor("Braces and Operators//Comma", RtColors.COMMA),
            AttributesDescriptor("Braces and Operators//Semicolon", RtColors.SEMICOLON),
            AttributesDescriptor("Braces and Operators//Dot", RtColors.DOT),
            AttributesDescriptor("Bad character", RtColors.BAD_CHARACTER),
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
            AttributesDescriptor("Keyword", AnttColors.KEYWORD),
            AttributesDescriptor("Sign", AnttColors.SIGN),
            AttributesDescriptor("Sort", AnttColors.SORT),
            AttributesDescriptor("Names//Default", AnttColors.NAME),
            AttributesDescriptor("Names//Declaration", AnttColors.DECLARATION),
            AttributesDescriptor("Names//Type", AnttColors.TYPE_NAME),
            AttributesDescriptor("Names//Operator", AnttColors.OPERATOR),
            AttributesDescriptor("Names//Module", AnttColors.MODULE),
            AttributesDescriptor("Names//Field", AnttColors.FIELD),
            AttributesDescriptor("Names//Bound variable", AnttColors.BINDER),
            AttributesDescriptor("Hole", AnttColors.HOLE),
            AttributesDescriptor("Literals//Numeral", AnttColors.NUMERAL),
            AttributesDescriptor("Literals//Text", AnttColors.TEXT),
            AttributesDescriptor("Comments//Line comment", AnttColors.LINE_COMMENT),
            AttributesDescriptor("Comments//Block comment", AnttColors.BLOCK_COMMENT),
            AttributesDescriptor("Braces//Parentheses", AnttColors.PARENTHESES),
            AttributesDescriptor("Braces//Braces", AnttColors.BRACES),
            AttributesDescriptor("Braces//Brackets", AnttColors.BRACKETS),
            AttributesDescriptor("Braces//Comma", AnttColors.COMMA),
            AttributesDescriptor("Braces//Semicolon", AnttColors.SEMICOLON),
            AttributesDescriptor("Braces//Dot", AnttColors.DOT),
            AttributesDescriptor("Bad character", AnttColors.BAD_CHARACTER),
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
