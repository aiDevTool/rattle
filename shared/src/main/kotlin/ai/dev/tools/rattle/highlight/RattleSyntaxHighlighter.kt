package ai.dev.tools.rattle.highlight

import ai.dev.tools.rattle.antt.highlight.AnttSyntaxHighlighter
import ai.dev.tools.rattle.antt.lexer.AnttLexer
import ai.dev.tools.rattle.antt.lexer.AnttTokenType
import ai.dev.tools.rattle.lexer.RattleLexer
import ai.dev.tools.rattle.lexer.RtTokens
import com.intellij.lexer.LayeredLexer
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as Default
import com.intellij.openapi.editor.HighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.TextAttributesKey.createTextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

object RtColors {
    @JvmField val KEYWORD = createTextAttributesKey("RATTLE_KEYWORD", Default.KEYWORD)
    /** `requires`, `ensures`, `ghost` and the other words of a contract. */
    @JvmField val CONTRACT_KEYWORD = createTextAttributesKey("RATTLE_CONTRACT_KEYWORD", Default.KEYWORD)
    @JvmField val RESERVED_KEYWORD = createTextAttributesKey("RATTLE_RESERVED_KEYWORD", Default.KEYWORD)
    @JvmField val IDENTIFIER = createTextAttributesKey("RATTLE_IDENTIFIER", Default.IDENTIFIER)
    @JvmField val LIFETIME = createTextAttributesKey("RATTLE_LIFETIME", Default.METADATA)
    @JvmField val NUMBER = createTextAttributesKey("RATTLE_NUMBER", Default.NUMBER)
    @JvmField val STRING = createTextAttributesKey("RATTLE_STRING", Default.STRING)
    @JvmField val CHAR = createTextAttributesKey("RATTLE_CHAR", Default.STRING)
    @JvmField val LINE_COMMENT = createTextAttributesKey("RATTLE_LINE_COMMENT", Default.LINE_COMMENT)
    @JvmField val BLOCK_COMMENT = createTextAttributesKey("RATTLE_BLOCK_COMMENT", Default.BLOCK_COMMENT)
    @JvmField val DOC_COMMENT = createTextAttributesKey("RATTLE_DOC_COMMENT", Default.DOC_COMMENT)
    @JvmField val OPERATOR = createTextAttributesKey("RATTLE_OPERATOR", Default.OPERATION_SIGN)
    @JvmField val PARENTHESES = createTextAttributesKey("RATTLE_PARENTHESES", Default.PARENTHESES)
    @JvmField val BRACKETS = createTextAttributesKey("RATTLE_BRACKETS", Default.BRACKETS)
    @JvmField val BRACES = createTextAttributesKey("RATTLE_BRACES", Default.BRACES)
    @JvmField val COMMA = createTextAttributesKey("RATTLE_COMMA", Default.COMMA)
    @JvmField val SEMICOLON = createTextAttributesKey("RATTLE_SEMICOLON", Default.SEMICOLON)
    @JvmField val DOT = createTextAttributesKey("RATTLE_DOT", Default.DOT)
    @JvmField val BAD_CHARACTER = createTextAttributesKey("RATTLE_BAD_CHARACTER", HighlighterColors.BAD_CHARACTER)

    // What the tree tells
    @JvmField val FUNCTION_DECLARATION = createTextAttributesKey("RATTLE_FUNCTION_DECLARATION", Default.FUNCTION_DECLARATION)
    @JvmField val FUNCTION_CALL = createTextAttributesKey("RATTLE_FUNCTION_CALL", Default.FUNCTION_CALL)
    @JvmField val METHOD_CALL = createTextAttributesKey("RATTLE_METHOD_CALL", Default.FUNCTION_CALL)
    @JvmField val MACRO = createTextAttributesKey("RATTLE_MACRO", Default.METADATA)
    @JvmField val ATTRIBUTE = createTextAttributesKey("RATTLE_ATTRIBUTE", Default.METADATA)
    /** `#[total]`, `#[never_panics]`, `#[unconfined]` and `#[partial]`, which are part of a contract. */
    @JvmField val CONTRACT_ATTRIBUTE = createTextAttributesKey("RATTLE_CONTRACT_ATTRIBUTE", Default.METADATA)
    @JvmField val STRUCT = createTextAttributesKey("RATTLE_STRUCT", Default.CLASS_NAME)
    @JvmField val ENUM = createTextAttributesKey("RATTLE_ENUM", Default.CLASS_NAME)
    @JvmField val ENUM_VARIANT = createTextAttributesKey("RATTLE_ENUM_VARIANT", Default.STATIC_FIELD)
    @JvmField val TRAIT = createTextAttributesKey("RATTLE_TRAIT", Default.INTERFACE_NAME)
    @JvmField val TYPE_ALIAS = createTextAttributesKey("RATTLE_TYPE_ALIAS", Default.CLASS_NAME)
    @JvmField val TYPE_PARAMETER = createTextAttributesKey("RATTLE_TYPE_PARAMETER", Default.CLASS_NAME)
    @JvmField val PRIMITIVE_TYPE = createTextAttributesKey("RATTLE_PRIMITIVE_TYPE", Default.KEYWORD)
    @JvmField val TYPE = createTextAttributesKey("RATTLE_TYPE", Default.CLASS_REFERENCE)
    @JvmField val FIELD = createTextAttributesKey("RATTLE_FIELD", Default.INSTANCE_FIELD)
    /** A ghost field or member, or a clause's name: it exists only in proofs. */
    @JvmField val GHOST_NAME = createTextAttributesKey("RATTLE_GHOST_NAME", Default.INSTANCE_FIELD)
    @JvmField val PARAMETER = createTextAttributesKey("RATTLE_PARAMETER", Default.PARAMETER)
    @JvmField val SELF = createTextAttributesKey("RATTLE_SELF", Default.KEYWORD)
    @JvmField val CONSTANT = createTextAttributesKey("RATTLE_CONSTANT", Default.CONSTANT)
    @JvmField val STATIC = createTextAttributesKey("RATTLE_STATIC", Default.GLOBAL_VARIABLE)
    @JvmField val MODULE = createTextAttributesKey("RATTLE_MODULE", Default.IDENTIFIER)
    @JvmField val LABEL = createTextAttributesKey("RATTLE_LABEL", Default.LABEL)
    @JvmField val MUTABLE_BINDING = createTextAttributesKey("RATTLE_MUTABLE_BINDING", Default.REASSIGNED_LOCAL_VARIABLE)
    @JvmField val UNSAFE = createTextAttributesKey("RATTLE_UNSAFE", Default.KEYWORD)
}

/** Colors a Rattle file from its tokens. The text of a clause is colored as AnTT. */
class RattleSyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer = object : LayeredLexer(RattleLexer()) {
        init {
            registerSelfStoppingLayer(AnttLexer(), arrayOf(RtTokens.ANTT_CODE), IElementType.EMPTY_ARRAY)
        }
    }

    override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> = pack(keyOf(tokenType))

    companion object {
        private val CONTRACT_KEYWORDS = TokenSet.orSet(
            TokenSet.create(RtTokens.REQUIRES, RtTokens.ENSURES, RtTokens.GHOST),
            RtTokens.CONTEXTUAL_CLAUSE_KEYWORDS,
        )
        private val PUNCTUATION_TYPES = RtTokens.PUNCTUATION.map { it.second }.toSet() +
            setOf(RtTokens.SHL, RtTokens.SHR, RtTokens.SHL_EQ, RtTokens.SHR_EQ, RtTokens.GE, RtTokens.AND_AND)

        fun keyOf(type: IElementType): TextAttributesKey? = when {
            type is AnttTokenType -> AnttSyntaxHighlighter.keyOf(type)
            CONTRACT_KEYWORDS.contains(type) -> RtColors.CONTRACT_KEYWORD
            type === RtTokens.RESERVED_KEYWORD -> RtColors.RESERVED_KEYWORD
            type === RtTokens.SELF_VALUE || type === RtTokens.SELF_TYPE -> RtColors.SELF
            type === RtTokens.UNSAFE -> RtColors.UNSAFE
            RtTokens.KEYWORD_SET.contains(type) -> RtColors.KEYWORD
            type === RtTokens.IDENTIFIER || type === RtTokens.UNDERSCORE -> RtColors.IDENTIFIER
            type === RtTokens.LIFETIME -> RtColors.LIFETIME
            RtTokens.NUMBERS.contains(type) -> RtColors.NUMBER
            RtTokens.STRING_LITERALS.contains(type) -> RtColors.STRING
            type === RtTokens.CHAR_LITERAL || type === RtTokens.BYTE_LITERAL -> RtColors.CHAR
            RtTokens.DOC_COMMENTS.contains(type) -> RtColors.DOC_COMMENT
            type === RtTokens.LINE_COMMENT -> RtColors.LINE_COMMENT
            type === RtTokens.BLOCK_COMMENT -> RtColors.BLOCK_COMMENT
            type === RtTokens.LPAREN || type === RtTokens.RPAREN -> RtColors.PARENTHESES
            type === RtTokens.LBRACKET || type === RtTokens.RBRACKET -> RtColors.BRACKETS
            type === RtTokens.LBRACE || type === RtTokens.RBRACE -> RtColors.BRACES
            type === RtTokens.COMMA -> RtColors.COMMA
            type === RtTokens.SEMICOLON -> RtColors.SEMICOLON
            type === RtTokens.DOT -> RtColors.DOT
            type === TokenType.BAD_CHARACTER -> RtColors.BAD_CHARACTER
            type in PUNCTUATION_TYPES -> RtColors.OPERATOR
            else -> null
        }
    }
}

class RattleSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter =
        RattleSyntaxHighlighter()
}
