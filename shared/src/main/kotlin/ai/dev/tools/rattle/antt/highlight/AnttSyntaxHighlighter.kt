package ai.dev.tools.rattle.antt.highlight

import ai.dev.tools.rattle.antt.lexer.AnttLexer
import ai.dev.tools.rattle.antt.lexer.AnttTokens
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
import com.intellij.psi.tree.IElementType

object AnttColors {
    @JvmField val KEYWORD = createTextAttributesKey("ANTT_KEYWORD", Default.KEYWORD)
    /** `→`, `×`, `:`, `=`, `↦`, `|`, `_` and `..` */
    @JvmField val SIGN = createTextAttributesKey("ANTT_SIGN", Default.OPERATION_SIGN)
    /** `𝕀` and `𝔽` */
    @JvmField val SORT = createTextAttributesKey("ANTT_SORT", Default.PREDEFINED_SYMBOL)
    @JvmField val NUMERAL = createTextAttributesKey("ANTT_NUMERAL", Default.NUMBER)
    @JvmField val TEXT = createTextAttributesKey("ANTT_TEXT", Default.STRING)
    @JvmField val LINE_COMMENT = createTextAttributesKey("ANTT_LINE_COMMENT", Default.LINE_COMMENT)
    @JvmField val BLOCK_COMMENT = createTextAttributesKey("ANTT_BLOCK_COMMENT", Default.BLOCK_COMMENT)
    /** `?`, `?name` and `{! .. !}`: a part of a proof that is still missing. */
    @JvmField val HOLE = createTextAttributesKey("ANTT_HOLE", Default.METADATA)
    @JvmField val NAME = createTextAttributesKey("ANTT_NAME", Default.IDENTIFIER)
    @JvmField val PARENTHESES = createTextAttributesKey("ANTT_PARENTHESES", Default.PARENTHESES)
    @JvmField val BRACES = createTextAttributesKey("ANTT_BRACES", Default.BRACES)
    @JvmField val BRACKETS = createTextAttributesKey("ANTT_BRACKETS", Default.BRACKETS)
    @JvmField val COMMA = createTextAttributesKey("ANTT_COMMA", Default.COMMA)
    @JvmField val SEMICOLON = createTextAttributesKey("ANTT_SEMICOLON", Default.SEMICOLON)
    @JvmField val DOT = createTextAttributesKey("ANTT_DOT", Default.DOT)
    @JvmField val BAD_CHARACTER = createTextAttributesKey("ANTT_BAD_CHARACTER", HighlighterColors.BAD_CHARACTER)

    // What only the place of a name tells
    /** The name that a signature declares. */
    @JvmField val DECLARATION = createTextAttributesKey("ANTT_DECLARATION", Default.FUNCTION_DECLARATION)
    /** A name that is written like a type's: `List`, `ℕ`. */
    @JvmField val TYPE_NAME = createTextAttributesKey("ANTT_TYPE_NAME", Default.CLASS_NAME)
    /** A name with no letter in it: `≡`, `++`, `∷`. */
    @JvmField val OPERATOR = createTextAttributesKey("ANTT_OPERATOR", Default.OPERATION_SIGN)
    /** A module's name in a path. */
    @JvmField val MODULE = createTextAttributesKey("ANTT_MODULE", Default.IDENTIFIER)
    /** A field after a dot: `known.requires`, `pair.0`. */
    @JvmField val FIELD = createTextAttributesKey("ANTT_FIELD", Default.INSTANCE_FIELD)
    /** A name that a `λ`, a `let` or a pattern binds. */
    @JvmField val BINDER = createTextAttributesKey("ANTT_BINDER", Default.PARAMETER)
}

class AnttSyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer = AnttLexer()

    override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> = pack(keyOf(tokenType))

    companion object {
        fun keyOf(type: IElementType): TextAttributesKey? = when {
            AnttTokens.KEYWORD_SET.contains(type) -> AnttColors.KEYWORD
            AnttTokens.SIGN_SET.contains(type) -> AnttColors.SIGN
            AnttTokens.SORT_SET.contains(type) -> AnttColors.SORT
            AnttTokens.NUMERALS.contains(type) -> AnttColors.NUMERAL
            AnttTokens.HOLES.contains(type) -> AnttColors.HOLE
            type === AnttTokens.TEXT -> AnttColors.TEXT
            type === AnttTokens.LINE_COMMENT -> AnttColors.LINE_COMMENT
            type === AnttTokens.BLOCK_COMMENT -> AnttColors.BLOCK_COMMENT
            type === AnttTokens.NAME -> AnttColors.NAME
            type === AnttTokens.LPAREN || type === AnttTokens.RPAREN -> AnttColors.PARENTHESES
            type === AnttTokens.LBRACE || type === AnttTokens.RBRACE ||
                type === AnttTokens.LINSTANCE || type === AnttTokens.RINSTANCE -> AnttColors.BRACES
            type === AnttTokens.LBRACK || type === AnttTokens.RBRACK -> AnttColors.BRACKETS
            type === AnttTokens.COMMA -> AnttColors.COMMA
            type === AnttTokens.SEMICOLON -> AnttColors.SEMICOLON
            type === AnttTokens.DOT || type === AnttTokens.AT -> AnttColors.DOT
            type === AnttTokens.BAD_CHARACTER -> AnttColors.BAD_CHARACTER
            else -> null
        }
    }
}

class AnttSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter =
        AnttSyntaxHighlighter()
}
