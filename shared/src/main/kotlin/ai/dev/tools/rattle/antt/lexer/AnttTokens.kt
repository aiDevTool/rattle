package ai.dev.tools.rattle.antt.lexer

import ai.dev.tools.rattle.lang.AnttLanguage
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

/** A token's kind. [spelling] is the text of a reserved word or a delimiter, and a name for any other kind. */
class AnttTokenType(val spelling: String) : IElementType(spelling, AnttLanguage) {
    override fun toString(): String = "Antt:$spelling"
}

/** The tokens of AnTT. `antt/tools/words/words.json` lists the reserved words, as AnTT's own lexer has them. */
object AnttTokens {
    @JvmField val LINE_COMMENT = AnttTokenType("LINE_COMMENT")
    @JvmField val BLOCK_COMMENT = AnttTokenType("BLOCK_COMMENT")

    /** A name, which may be an operator's, such as `◌+◌`, or hold an escape, such as `«in»`. */
    @JvmField val NAME = AnttTokenType("NAME")
    @JvmField val NUMERAL = AnttTokenType("NUMERAL")
    /** A byte, such as `b'a'`, which is a numeral too. */
    @JvmField val BYTE = AnttTokenType("BYTE")
    @JvmField val TEXT = AnttTokenType("TEXT")
    /** `?` or `?name` */
    @JvmField val HOLE = AnttTokenType("HOLE")
    @JvmField val HOLE_OPEN = AnttTokenType("{!")
    @JvmField val HOLE_CLOSE = AnttTokenType("!}")

    // Keywords
    @JvmField val DATA = AnttTokenType("data")
    @JvmField val RECORD = AnttTokenType("record")
    @JvmField val WHERE = AnttTokenType("where")
    @JvmField val MODULE = AnttTokenType("module")
    @JvmField val MUTUAL = AnttTokenType("mutual")
    @JvmField val DERIVING = AnttTokenType("deriving")
    @JvmField val USE = AnttTokenType("use")
    @JvmField val MOD = AnttTokenType("mod")
    @JvmField val PUB = AnttTokenType("pub")
    @JvmField val PACKAGE = AnttTokenType("package")
    @JvmField val UNFOLDABLE = AnttTokenType("unfoldable")
    @JvmField val ABBREV = AnttTokenType("abbrev")
    @JvmField val AXIOM = AnttTokenType("axiom")
    @JvmField val UNFOLD = AnttTokenType("unfold")
    @JvmField val OPEN = AnttTokenType("open")
    @JvmField val UNFOLDING = AnttTokenType("unfolding")
    @JvmField val RULESET = AnttTokenType("ruleset")
    @JvmField val LET = AnttTokenType("let")
    @JvmField val IN = AnttTokenType("in")
    @JvmField val DO = AnttTokenType("do")
    @JvmField val ELIM = AnttTokenType("elim")
    @JvmField val AS = AnttTokenType("as")
    @JvmField val INFIX = AnttTokenType("infix")
    @JvmField val INFIXL = AnttTokenType("infixl")
    @JvmField val INFIXR = AnttTokenType("infixr")
    @JvmField val TYPE = AnttTokenType("Type")
    @JvmField val COE = AnttTokenType("coe")
    @JvmField val FCOE = AnttTokenType("fcoe")
    @JvmField val TCOE = AnttTokenType("tcoe")
    @JvmField val HCOM = AnttTokenType("hcom")
    @JvmField val COM = AnttTokenType("com")
    @JvmField val LAMBDA = AnttTokenType("λ")

    // Words that are reserved only in some places
    @JvmField val FROM = AnttTokenType("from")
    @JvmField val INSTANCE = AnttTokenType("instance")
    @JvmField val PATTERN = AnttTokenType("pattern")

    // Sorts
    @JvmField val INTERVAL = AnttTokenType("𝕀")
    @JvmField val COFIBRATION = AnttTokenType("𝔽")

    // Signs
    @JvmField val ARROW = AnttTokenType("→")
    @JvmField val TIMES = AnttTokenType("×")
    @JvmField val COLON = AnttTokenType(":")
    @JvmField val EQ = AnttTokenType("=")
    @JvmField val MAPS_TO = AnttTokenType("↦")
    @JvmField val BAR = AnttTokenType("|")
    @JvmField val LBRACK = AnttTokenType("[")
    @JvmField val RBRACK = AnttTokenType("]")
    @JvmField val UNDERSCORE = AnttTokenType("_")
    @JvmField val DOT_DOT = AnttTokenType("..")

    // Delimiters
    @JvmField val LPAREN = AnttTokenType("(")
    @JvmField val RPAREN = AnttTokenType(")")
    @JvmField val LBRACE = AnttTokenType("{")
    @JvmField val RBRACE = AnttTokenType("}")
    @JvmField val LINSTANCE = AnttTokenType("⦃")
    @JvmField val RINSTANCE = AnttTokenType("⦄")
    @JvmField val COMMA = AnttTokenType(",")
    @JvmField val SEMICOLON = AnttTokenType(";")
    @JvmField val DOT = AnttTokenType(".")
    @JvmField val AT = AnttTokenType("@")

    @JvmField val WHITE_SPACE: IElementType = TokenType.WHITE_SPACE
    @JvmField val BAD_CHARACTER: IElementType = TokenType.BAD_CHARACTER

    /** The characters that end a name. */
    const val DELIMITERS = "\"(),.;@{}«»⦃⦄"

    @JvmField
    val KEYWORDS: Map<String, IElementType> = listOf<AnttTokenType>(
        DATA, RECORD, WHERE, MODULE, MUTUAL, DERIVING, USE, MOD, PUB, PACKAGE, UNFOLDABLE, ABBREV, AXIOM, UNFOLD,
        OPEN, UNFOLDING, RULESET, LET, IN, DO, ELIM, AS, INFIX, INFIXL, INFIXR, TYPE, COE, FCOE, TCOE, HCOM, COM,
        LAMBDA,
    ).associateBy { it.spelling }

    @JvmField
    val SORTS: Map<String, IElementType> = listOf<AnttTokenType>(INTERVAL, COFIBRATION).associateBy { it.spelling }

    @JvmField
    val SIGNS: Map<String, IElementType> =
        listOf<AnttTokenType>(ARROW, TIMES, COLON, EQ, MAPS_TO, BAR, LBRACK, RBRACK, UNDERSCORE).associateBy { it.spelling }

    /** The words that may stand in front of a declaration, in their order. */
    @JvmField
    val MARKS: List<String> = listOf("instance", "pattern", "unfoldable", "abbrev", "axiom", "pub")

    /** Every word that a name can't be, unless it is written between `«` and `»`. */
    @JvmField
    val RESERVED_WORDS: Set<String> = KEYWORDS.keys + SORTS.keys + SIGNS.keys + ".."

    @JvmField val COMMENTS = TokenSet.create(LINE_COMMENT, BLOCK_COMMENT)

    @JvmField
    val KEYWORD_SET = TokenSet.create(*KEYWORDS.values.toTypedArray(), FROM, INSTANCE, PATTERN)

    @JvmField val SORT_SET = TokenSet.create(INTERVAL, COFIBRATION)

    @JvmField
    val SIGN_SET = TokenSet.create(ARROW, TIMES, COLON, EQ, MAPS_TO, BAR, UNDERSCORE, DOT_DOT)

    @JvmField val HOLES = TokenSet.create(HOLE, HOLE_OPEN, HOLE_CLOSE)

    @JvmField val NUMERALS = TokenSet.create(NUMERAL, BYTE)
}
