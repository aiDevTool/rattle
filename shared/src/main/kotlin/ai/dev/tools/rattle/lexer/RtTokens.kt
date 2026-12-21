package ai.dev.tools.rattle.lexer

import ai.dev.tools.rattle.lang.RattleLanguage
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

/** A token's kind. [spelling] is the text of a keyword or of punctuation, and a name for any other kind. */
class RtTokenType(val spelling: String) : IElementType(spelling, RattleLanguage) {
    override fun toString(): String = "Rt:$spelling"
}

/**
 * The tokens of Rattle, after `compiler/syntax/specs/Tokens.antt`.
 *
 * The compiler has one `Quoted` and one `Number` kind; the IDE splits them so that each literal can be
 * colored and checked by its own rules.
 */
object RtTokens {
    // Trivia
    @JvmField val LINE_COMMENT = RtTokenType("LINE_COMMENT")
    @JvmField val BLOCK_COMMENT = RtTokenType("BLOCK_COMMENT")
    /** `/// ..` */
    @JvmField val OUTER_LINE_DOC = RtTokenType("OUTER_LINE_DOC")
    /** `//! ..` */
    @JvmField val INNER_LINE_DOC = RtTokenType("INNER_LINE_DOC")
    /** `/** .. */` */
    @JvmField val OUTER_BLOCK_DOC = RtTokenType("OUTER_BLOCK_DOC")
    /** `/*! .. */` */
    @JvmField val INNER_BLOCK_DOC = RtTokenType("INNER_BLOCK_DOC")

    // Words and literals
    @JvmField val IDENTIFIER = RtTokenType("IDENTIFIER")
    /** A lifetime or a label. */
    @JvmField val LIFETIME = RtTokenType("LIFETIME")
    @JvmField val INTEGER_LITERAL = RtTokenType("INTEGER_LITERAL")
    @JvmField val FLOAT_LITERAL = RtTokenType("FLOAT_LITERAL")
    @JvmField val STRING_LITERAL = RtTokenType("STRING_LITERAL")
    @JvmField val RAW_STRING_LITERAL = RtTokenType("RAW_STRING_LITERAL")
    @JvmField val BYTE_STRING_LITERAL = RtTokenType("BYTE_STRING_LITERAL")
    @JvmField val RAW_BYTE_STRING_LITERAL = RtTokenType("RAW_BYTE_STRING_LITERAL")
    @JvmField val C_STRING_LITERAL = RtTokenType("C_STRING_LITERAL")
    @JvmField val RAW_C_STRING_LITERAL = RtTokenType("RAW_C_STRING_LITERAL")
    @JvmField val CHAR_LITERAL = RtTokenType("CHAR_LITERAL")
    @JvmField val BYTE_LITERAL = RtTokenType("BYTE_LITERAL")
    /** A keyword that the language doesn't use yet. */
    @JvmField val RESERVED_KEYWORD = RtTokenType("RESERVED_KEYWORD")

    /** The AnTT text between the braces of a clause, a ghost member or a `prove!`. */
    @JvmField val ANTT_CODE = RtTokenType("ANTT_CODE")

    // Keywords
    @JvmField val UNDERSCORE = RtTokenType("_")
    @JvmField val SELF_TYPE = RtTokenType("Self")
    @JvmField val AS = RtTokenType("as")
    @JvmField val ASYNC = RtTokenType("async")
    @JvmField val AWAIT = RtTokenType("await")
    @JvmField val BREAK = RtTokenType("break")
    @JvmField val CONST = RtTokenType("const")
    @JvmField val CONTINUE = RtTokenType("continue")
    @JvmField val CRATE = RtTokenType("crate")
    @JvmField val DO = RtTokenType("do")
    @JvmField val DYN = RtTokenType("dyn")
    @JvmField val ELSE = RtTokenType("else")
    @JvmField val ENSURES = RtTokenType("ensures")
    @JvmField val ENUM = RtTokenType("enum")
    @JvmField val EXTERN = RtTokenType("extern")
    @JvmField val FALSE = RtTokenType("false")
    @JvmField val FINAL = RtTokenType("final")
    @JvmField val FN = RtTokenType("fn")
    @JvmField val FOR = RtTokenType("for")
    @JvmField val GHOST = RtTokenType("ghost")
    @JvmField val IF = RtTokenType("if")
    @JvmField val IMPL = RtTokenType("impl")
    @JvmField val IN = RtTokenType("in")
    @JvmField val LET = RtTokenType("let")
    @JvmField val LOOP = RtTokenType("loop")
    @JvmField val MATCH = RtTokenType("match")
    @JvmField val MOD = RtTokenType("mod")
    @JvmField val MOVE = RtTokenType("move")
    @JvmField val MUT = RtTokenType("mut")
    @JvmField val PUB = RtTokenType("pub")
    @JvmField val REF = RtTokenType("ref")
    @JvmField val REQUIRES = RtTokenType("requires")
    @JvmField val RETURN = RtTokenType("return")
    @JvmField val SELF_VALUE = RtTokenType("self")
    @JvmField val STATIC = RtTokenType("static")
    @JvmField val STRUCT = RtTokenType("struct")
    @JvmField val SUPER = RtTokenType("super")
    @JvmField val TRAIT = RtTokenType("trait")
    @JvmField val TRUE = RtTokenType("true")
    @JvmField val TYPE = RtTokenType("type")
    @JvmField val UNSAFE = RtTokenType("unsafe")
    @JvmField val USE = RtTokenType("use")
    @JvmField val WHERE = RtTokenType("where")
    @JvmField val WHILE = RtTokenType("while")

    // Words that are keywords only where a clause may start. Anywhere else they are identifiers.
    @JvmField val ALWAYS = RtTokenType("always")
    @JvmField val CANCELED = RtTokenType("canceled")
    @JvmField val PANICS_ONLY_IF = RtTokenType("panics_only_if")
    @JvmField val SPEC = RtTokenType("spec")
    @JvmField val TOTAL_IF = RtTokenType("total_if")

    // Words that the parser reads as keywords in one place each. The lexer gives them as identifiers.
    /** `&pin mut`, `&pin const`, `pin` before a field, a parameter or a binding. */
    @JvmField val PIN = RtTokenType("pin")
    /** `&raw const` and `&raw mut`. */
    @JvmField val RAW = RtTokenType("raw")
    /** `safe fn` and `safe static`, in an `extern` block. */
    @JvmField val SAFE = RtTokenType("safe")
    /** `asm fn`, whose body is machine code. */
    @JvmField val ASM = RtTokenType("asm")
    /** A universe level among generic parameters: `<level l>`. */
    @JvmField val LEVEL = RtTokenType("level")
    /** `logic l`, among a `where`'s predicates. */
    @JvmField val LOGIC = RtTokenType("logic")
    /** `do { .. } finally { .. }` */
    @JvmField val FINALLY = RtTokenType("finally")
    @JvmField val MACRO_RULES = RtTokenType("macro_rules")

    // Punctuation
    @JvmField val SHL_EQ = RtTokenType("<<=")
    @JvmField val SHR_EQ = RtTokenType(">>=")
    @JvmField val DOT_DOT_EQ = RtTokenType("..=")
    @JvmField val SHL = RtTokenType("<<")
    @JvmField val SHR = RtTokenType(">>")
    @JvmField val LE = RtTokenType("<=")
    @JvmField val GE = RtTokenType(">=")
    @JvmField val EQ_EQ = RtTokenType("==")
    @JvmField val NE = RtTokenType("!=")
    @JvmField val AND_AND = RtTokenType("&&")
    @JvmField val OR_OR = RtTokenType("||")
    @JvmField val COLON_COLON = RtTokenType("::")
    @JvmField val ARROW = RtTokenType("->")
    @JvmField val FAT_ARROW = RtTokenType("=>")
    @JvmField val DOT_DOT = RtTokenType("..")
    @JvmField val PLUS_EQ = RtTokenType("+=")
    @JvmField val MINUS_EQ = RtTokenType("-=")
    @JvmField val STAR_EQ = RtTokenType("*=")
    @JvmField val SLASH_EQ = RtTokenType("/=")
    @JvmField val PERCENT_EQ = RtTokenType("%=")
    @JvmField val AND_EQ = RtTokenType("&=")
    @JvmField val OR_EQ = RtTokenType("|=")
    @JvmField val CARET_EQ = RtTokenType("^=")
    @JvmField val PLUS = RtTokenType("+")
    @JvmField val MINUS = RtTokenType("-")
    @JvmField val STAR = RtTokenType("*")
    @JvmField val SLASH = RtTokenType("/")
    @JvmField val PERCENT = RtTokenType("%")
    @JvmField val AND = RtTokenType("&")
    @JvmField val OR = RtTokenType("|")
    @JvmField val CARET = RtTokenType("^")
    @JvmField val LT = RtTokenType("<")
    @JvmField val GT = RtTokenType(">")
    @JvmField val EQ = RtTokenType("=")
    @JvmField val BANG = RtTokenType("!")
    @JvmField val LPAREN = RtTokenType("(")
    @JvmField val RPAREN = RtTokenType(")")
    @JvmField val LBRACKET = RtTokenType("[")
    @JvmField val RBRACKET = RtTokenType("]")
    @JvmField val LBRACE = RtTokenType("{")
    @JvmField val RBRACE = RtTokenType("}")
    @JvmField val COMMA = RtTokenType(",")
    @JvmField val COLON = RtTokenType(":")
    @JvmField val SEMICOLON = RtTokenType(";")
    @JvmField val DOT = RtTokenType(".")
    @JvmField val QUESTION = RtTokenType("?")
    @JvmField val POUND = RtTokenType("#")
    @JvmField val AT = RtTokenType("@")
    /** `$`, which only a macro's rules and arguments may hold. */
    @JvmField val DOLLAR = RtTokenType("$")

    /** The spelling of each keyword. The reserved words are in [RESERVED_WORDS]. */
    @JvmField
    val KEYWORDS: Map<String, IElementType> = listOf<RtTokenType>(
        UNDERSCORE, SELF_TYPE, AS, ASYNC, AWAIT, BREAK, CONST, CONTINUE, CRATE, DO, DYN, ELSE, ENSURES, ENUM,
        EXTERN, FALSE, FINAL, FN, FOR, GHOST, IF, IMPL, IN, LET, LOOP, MATCH, MOD, MOVE, MUT, PUB, REF, REQUIRES,
        RETURN, SELF_VALUE, STATIC, STRUCT, SUPER, TRAIT, TRUE, TYPE, UNSAFE, USE, WHERE, WHILE,
    ).associateBy { it.spelling }

    @JvmField
    val RESERVED_WORDS: Set<String> = setOf(
        "abstract", "become", "box", "gen", "macro", "override", "priv", "try", "typeof", "unsized", "virtual",
        "yield",
    )

    /** The words that start a clause only where one may stand. */
    @JvmField
    val CLAUSE_WORDS: Map<String, IElementType> =
        listOf<RtTokenType>(ALWAYS, CANCELED, PANICS_ONLY_IF, SPEC, TOTAL_IF).associateBy { it.spelling }

    /** Keywords that may not be written as a raw name, such as `r#crate`. */
    @JvmField
    val NEVER_RAW: Set<String> = setOf("_", "crate", "Self", "self", "super", "ensures", "ghost", "requires")

    /**
     * The longest come first, and the first that fits is taken.
     *
     * The grammar reads one byte of `>>`, `>=`, `<<` and `&&` where a list of generic arguments ends or
     * starts, and where a reference's type or pattern nests. A parser here can't split a token, so the lexer
     * gives those as single characters, and the parser joins them where an operator may stand: see
     * [SHL], [SHR], [SHL_EQ], [SHR_EQ], [GE] and [AND_AND].
     */
    @JvmField
    val PUNCTUATION: List<Pair<String, IElementType>> = listOf<RtTokenType>(
        DOT_DOT_EQ, LE, EQ_EQ, NE, OR_OR, COLON_COLON, ARROW, FAT_ARROW,
        DOT_DOT, PLUS_EQ, MINUS_EQ, STAR_EQ, SLASH_EQ, PERCENT_EQ, AND_EQ, OR_EQ, CARET_EQ, PLUS, MINUS, STAR,
        SLASH, PERCENT, AND, OR, CARET, LT, GT, EQ, BANG, LPAREN, RPAREN, LBRACKET, RBRACKET, LBRACE, RBRACE,
        COMMA, COLON, SEMICOLON, DOT, QUESTION, POUND, AT, DOLLAR,
    ).map { it.spelling to it }

    @JvmField val WHITE_SPACE: IElementType = TokenType.WHITE_SPACE
    @JvmField val BAD_CHARACTER: IElementType = TokenType.BAD_CHARACTER

    @JvmField
    val DOC_COMMENTS = TokenSet.create(OUTER_LINE_DOC, INNER_LINE_DOC, OUTER_BLOCK_DOC, INNER_BLOCK_DOC)

    @JvmField
    val COMMENTS = TokenSet.orSet(TokenSet.create(LINE_COMMENT, BLOCK_COMMENT), DOC_COMMENTS)

    @JvmField
    val STRING_LITERALS = TokenSet.create(
        STRING_LITERAL, RAW_STRING_LITERAL, BYTE_STRING_LITERAL, RAW_BYTE_STRING_LITERAL, C_STRING_LITERAL,
        RAW_C_STRING_LITERAL,
    )

    @JvmField
    val QUOTED = TokenSet.orSet(STRING_LITERALS, TokenSet.create(CHAR_LITERAL, BYTE_LITERAL))

    @JvmField
    val NUMBERS = TokenSet.create(INTEGER_LITERAL, FLOAT_LITERAL)

    @JvmField
    val LITERALS = TokenSet.orSet(QUOTED, NUMBERS, TokenSet.create(TRUE, FALSE))

    @JvmField
    val CONTEXTUAL_CLAUSE_KEYWORDS = TokenSet.create(ALWAYS, CANCELED, PANICS_ONLY_IF, SPEC, TOTAL_IF)

    /** The words that only the parser knows for keywords. */
    @JvmField
    val PARSER_KEYWORDS = TokenSet.create(PIN, RAW, SAFE, ASM, LEVEL, LOGIC, FINALLY, MACRO_RULES)

    @JvmField
    val KEYWORD_SET: TokenSet = TokenSet.orSet(
        TokenSet.create(*KEYWORDS.values.filter { it !== UNDERSCORE }.toTypedArray()),
        CONTEXTUAL_CLAUSE_KEYWORDS,
        PARSER_KEYWORDS,
        TokenSet.create(RESERVED_KEYWORD),
    )
}
