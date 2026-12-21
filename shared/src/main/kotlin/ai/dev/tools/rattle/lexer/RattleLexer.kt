package ai.dev.tools.rattle.lexer

import com.intellij.lexer.LexerBase
import com.intellij.psi.tree.IElementType

/**
 * Rattle's lexer, after `compiler/syntax/specs/Tokens.antt`.
 *
 * The compiler's lexer has no state: its parser asks for AnTT text where the grammar has some. An editor
 * colors a file from its tokens alone, so this lexer follows just enough of the grammar to know where a
 * clause, a ghost member or a `prove!` holds AnTT text. It reads those braces by AnTT's rules, and gives
 * the text between them as one [RtTokens.ANTT_CODE].
 *
 * The state is a small number, so the lexer can start again at any token.
 */
class RattleLexer : LexerBase() {
    private var buffer: CharSequence = ""
    private var bufferEnd = 0
    private var tokenStart = 0
    private var tokenEnd = 0
    private var tokenType: IElementType? = null
    private var state = 0
    private var nextState = 0

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        bufferEnd = endOffset
        tokenStart = startOffset
        tokenEnd = startOffset
        nextState = initialState
        advance()
    }

    override fun getState(): Int = state

    override fun getTokenType(): IElementType? = tokenType

    override fun getTokenStart(): Int = tokenStart

    override fun getTokenEnd(): Int = tokenEnd

    override fun getBufferSequence(): CharSequence = buffer

    override fun getBufferEnd(): Int = bufferEnd

    override fun advance() {
        tokenStart = tokenEnd
        state = nextState
        if (tokenStart >= bufferEnd) {
            tokenType = null
            return
        }
        when (state and MODE_MASK) {
            ANTT_BODY -> {
                val close = AnttText.close(buffer, tokenStart, bufferEnd)
                if (close > tokenStart + 1) {
                    tokenType = RtTokens.ANTT_CODE
                    tokenEnd = close - 1
                    nextState = (state and AFTER_GHOST) or ANTT_CLOSE
                    return
                }
                if (close < 0) {
                    // Only a lexer that was started in the middle of a text that has since changed comes here.
                    state = NORMAL
                    lexCode()
                    return
                }
                closeAntt()
            }
            ANTT_CLOSE -> closeAntt()
            else -> lexCode()
        }
    }

    private fun closeAntt() {
        tokenType = RtTokens.RBRACE
        tokenEnd = tokenStart + 1
        nextState = (if (state and AFTER_GHOST != 0) GHOST_AFTER else NORMAL) or PREVIOUS_ENDS_A_SIGNATURE
    }

    private fun lexCode() {
        val (type, end) = RattleTokenizer.tokenAt(buffer, tokenStart, bufferEnd)
        tokenType = type
        tokenEnd = end
        if (type === RtTokens.WHITE_SPACE || RtTokens.COMMENTS.contains(type)) {
            nextState = state
            return
        }
        val mode = transition(state and MODE_MASK, type)
        nextState = mode or (if (endsASignature(tokenType!!)) PREVIOUS_ENDS_A_SIGNATURE else 0)
    }

    /** The mode after a token of this kind. It may change [tokenType]. */
    private fun transition(mode: Int, type: IElementType): Int {
        when (mode) {
            CLAUSE_HEAD -> when (type) {
                RtTokens.STAR, RtTokens.IDENTIFIER -> return CLAUSE_HEAD
                RtTokens.LBRACE -> return openAntt(0)
            }
            GHOST -> when (type) {
                RtTokens.LBRACE -> return openAntt(0)
                RtTokens.IDENTIFIER -> return GHOST_NAME
            }
            GHOST_NAME, GHOST_AFTER -> if (type === RtTokens.EQ || (mode == GHOST_NAME && type === RtTokens.COLON)) {
                return GHOST_SIGN
            }
            GHOST_SIGN -> if (type === RtTokens.LBRACE) return openAntt(AFTER_GHOST)
            FOR -> if (RtTokens.STRING_LITERALS.contains(type)) return CLAUSE_HEAD
            PROVE -> if (type === RtTokens.BANG) return CLAUSE_HEAD
        }
        return when (type) {
            RtTokens.REQUIRES, RtTokens.ENSURES -> CLAUSE_HEAD
            RtTokens.GHOST -> GHOST
            RtTokens.FOR -> FOR
            RtTokens.IDENTIFIER -> {
                val length = tokenEnd - tokenStart
                if (length == 5 && regionMatches("prove")) return PROVE
                val clause = clauseWord()
                if (clause != null && state and PREVIOUS_ENDS_A_SIGNATURE != 0 && clauseFollows()) {
                    tokenType = clause
                    CLAUSE_HEAD
                } else {
                    NORMAL
                }
            }
            else -> NORMAL
        }
    }

    private fun openAntt(after: Int): Int =
        if (AnttText.close(buffer, tokenEnd, bufferEnd) < 0) NORMAL else ANTT_BODY or after

    private fun regionMatches(word: String): Boolean {
        if (tokenEnd - tokenStart != word.length) return false
        for (i in word.indices) if (buffer[tokenStart + i] != word[i]) return false
        return true
    }

    private fun clauseWord(): IElementType? {
        for ((word, type) in RtTokens.CLAUSE_WORDS) if (regionMatches(word)) return type
        return null
    }

    /** Whether a `{` or a name comes next, as `at_clause` asks of the second token. */
    private fun clauseFollows(): Boolean {
        var at = tokenEnd
        while (at < bufferEnd) {
            val (type, end) = RattleTokenizer.tokenAt(buffer, at, bufferEnd)
            if (type === RtTokens.WHITE_SPACE || RtTokens.COMMENTS.contains(type)) {
                at = end
                continue
            }
            return type === RtTokens.LBRACE || type === RtTokens.IDENTIFIER
        }
        return false
    }

    companion object {
        private const val MODE_MASK = 15

        private const val NORMAL = 0
        /** After the word of a clause, as in `requires`, `ensures*` and `always io`. A `{` opens AnTT text. */
        private const val CLAUSE_HEAD = 1
        /** After `ghost`. */
        private const val GHOST = 2
        /** After `ghost name`. */
        private const val GHOST_NAME = 3
        /** After `ghost name:` or `ghost name =`. A `{` opens AnTT text. */
        private const val GHOST_SIGN = 4
        /** After the text of a ghost member, which an `=` and a second text may follow. */
        private const val GHOST_AFTER = 5
        /** After `for`, which starts a clause if a string follows. */
        private const val FOR = 6
        /** After the name `prove`. */
        private const val PROVE = 7
        /** After the `{` of AnTT text. */
        private const val ANTT_BODY = 8
        /** At the `}` of AnTT text. */
        private const val ANTT_CLOSE = 9

        /** The last token may end a signature, so one of [RtTokens.CLAUSE_WORDS] may start a clause here. */
        private const val PREVIOUS_ENDS_A_SIGNATURE = 16
        /** The AnTT text is a ghost member's. */
        private const val AFTER_GHOST = 32

        private fun endsASignature(type: IElementType): Boolean = when (type) {
            RtTokens.RPAREN, RtTokens.RBRACKET, RtTokens.GT, RtTokens.IDENTIFIER, RtTokens.BANG,
            RtTokens.UNDERSCORE, RtTokens.SELF_TYPE, RtTokens.LIFETIME, RtTokens.COMMA, RtTokens.OR,
            RtTokens.OR_OR, RtTokens.ASYNC, RtTokens.MOVE, RtTokens.INTEGER_LITERAL,
            -> true
            else -> false
        }
    }
}

/** How a text splits into tokens, with no memory of what came before. */
object RattleTokenizer {
    private fun at(text: CharSequence, index: Int, end: Int): Char = if (index < end) text[index] else '\u0000'

    fun isWordChar(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_'

    private fun isDigit(c: Char): Boolean = c in '0'..'9'

    private fun isWhitespace(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000C'

    fun wordEnd(text: CharSequence, start: Int, end: Int): Int {
        var i = start
        while (i < end && isWordChar(text[i])) i++
        return i
    }

    private fun decimalEnd(text: CharSequence, start: Int, end: Int): Int {
        var i = start
        while (i < end && (isDigit(text[i]) || text[i] == '_')) i++
        return i
    }

    /** The first token of the text from [start], and where it ends. */
    fun tokenAt(text: CharSequence, start: Int, end: Int): Pair<IElementType, Int> {
        val first = text[start]
        val second = at(text, start + 1, end)
        if (isWhitespace(first)) {
            var i = start + 1
            while (i < end && isWhitespace(text[i])) i++
            return RtTokens.WHITE_SPACE to i
        }
        if (first == '/' && second == '/') return lineComment(text, start, end)
        if (first == '/' && second == '*') return blockComment(text, start, end)
        if (!isWordChar(first)) {
            if (first == '"' || first == '\'') return quoted(text, start, end, RtTokens.STRING_LITERAL, RtTokens.CHAR_LITERAL)
            if (first.code < 0x80) {
                for ((spelling, type) in RtTokens.PUNCTUATION) {
                    if (startsWith(text, start, end, spelling)) return type to start + spelling.length
                }
                return RtTokens.BAD_CHARACTER to start + 1
            }
            var i = start + 1
            while (i < end && text[i].code >= 0x80) i++
            return RtTokens.BAD_CHARACTER to i
        }
        if (isDigit(first)) return number(text, start, end)
        rawString(text, start, end)?.let { return it }
        if (first == 'b' && (second == '"' || second == '\'') && !lifetimeIsSecond(text, start, end)) {
            val (type, tokenEnd) = quoted(text, start + 1, end, RtTokens.BYTE_STRING_LITERAL, RtTokens.BYTE_LITERAL)
            return if (type === RtTokens.BAD_CHARACTER) type to start + 2 else type to tokenEnd
        }
        if (first == 'c' && second == '"') {
            return quoted(text, start + 1, end, RtTokens.C_STRING_LITERAL, RtTokens.C_STRING_LITERAL)
        }
        if (first == 'r' && second == '#' && isWordChar(at(text, start + 2, end))) {
            val wordEnd = wordEnd(text, start + 2, end)
            val word = text.subSequence(start + 2, wordEnd).toString()
            val isKeyword = word in RtTokens.KEYWORDS || word in RtTokens.RESERVED_WORDS
            if (isKeyword && word !in RtTokens.NEVER_RAW) return RtTokens.IDENTIFIER to wordEnd
        }
        val wordEnd = wordEnd(text, start, end)
        val word = text.subSequence(start, wordEnd).toString()
        val type = RtTokens.KEYWORDS[word] ?: if (word in RtTokens.RESERVED_WORDS) RtTokens.RESERVED_KEYWORD else RtTokens.IDENTIFIER
        return type to wordEnd
    }

    private fun startsWith(text: CharSequence, start: Int, end: Int, prefix: String): Boolean {
        if (start + prefix.length > end) return false
        for (i in prefix.indices) if (text[start + i] != prefix[i]) return false
        return true
    }

    private fun lineComment(text: CharSequence, start: Int, end: Int): Pair<IElementType, Int> {
        var i = start + 2
        while (i < end && text[i] != '\n') i++
        val third = at(text, start + 2, end)
        val type = when {
            third == '/' && at(text, start + 3, end) != '/' -> RtTokens.OUTER_LINE_DOC
            third == '!' -> RtTokens.INNER_LINE_DOC
            else -> RtTokens.LINE_COMMENT
        }
        return type to i
    }

    /** Block comments nest. One that is never closed takes the rest of the text. */
    private fun blockComment(text: CharSequence, start: Int, end: Int): Pair<IElementType, Int> {
        var depth = 1
        var i = start + 2
        while (i < end && depth > 0) {
            val c = text[i]
            val next = at(text, i + 1, end)
            if (c == '/' && next == '*') {
                depth++
                i += 2
            } else if (c == '*' && next == '/') {
                depth--
                i += 2
            } else {
                i++
            }
        }
        val third = at(text, start + 2, end)
        val fourth = at(text, start + 3, end)
        val type = when {
            third == '*' && fourth != '*' && fourth != '/' && i - start > 4 -> RtTokens.OUTER_BLOCK_DOC
            third == '!' -> RtTokens.INNER_BLOCK_DOC
            else -> RtTokens.BLOCK_COMMENT
        }
        return type to i
    }

    /** As in `b'a`, which is a name and a lifetime. */
    private fun lifetimeIsSecond(text: CharSequence, start: Int, end: Int): Boolean =
        at(text, start + 1, end) == '\'' && isWordChar(at(text, start + 2, end)) && at(text, start + 3, end) != '\''

    /** A string, a character or a lifetime, from its quote on. */
    private fun quoted(
        text: CharSequence,
        start: Int,
        end: Int,
        stringType: IElementType,
        charType: IElementType,
    ): Pair<IElementType, Int> {
        val quote = text[start]
        val first = at(text, start + 1, end)
        val charLen = if (first.isHighSurrogate()) 2 else 1
        if (quote == '"' || first == '\\' || (start + 1 < end && at(text, start + 1 + charLen, end) == quote)) {
            var i = start + 1
            var escaped = false
            while (i < end) {
                val c = text[i]
                if (!escaped && c == quote) return (if (quote == '"') stringType else charType) to i + 1
                escaped = !escaped && c == '\\'
                i++
            }
            // The compiler reads a quote that is never closed as an unknown byte. A string that is being typed
            // should not turn the rest of its line into code, so here it runs to the end of its line.
            if (quote == '"') {
                var lineEnd = start + 1
                while (lineEnd < end && text[lineEnd] != '\n') lineEnd++
                return stringType to lineEnd
            }
            return RtTokens.BAD_CHARACTER to start + 1
        }
        if (isWordChar(first)) return RtTokens.LIFETIME to wordEnd(text, start + 1, end)
        return RtTokens.BAD_CHARACTER to start + 1
    }

    /** Raw strings, such as `r"\"` and `br#"""#`. One that is never closed takes the rest of the text. */
    private fun rawString(text: CharSequence, start: Int, end: Int): Pair<IElementType, Int>? {
        val first = text[start]
        val afterLetters = if (first == 'b' || first == 'c') 2 else 1
        if (at(text, start + afterLetters - 1, end) != 'r') return null
        var hashes = 0
        while (at(text, start + afterLetters + hashes, end) == '#') hashes++
        if (at(text, start + afterLetters + hashes, end) != '"') return null
        val type = when {
            afterLetters == 1 -> RtTokens.RAW_STRING_LITERAL
            first == 'b' -> RtTokens.RAW_BYTE_STRING_LITERAL
            else -> RtTokens.RAW_C_STRING_LITERAL
        }
        var i = start + afterLetters + hashes + 1
        while (i < end) {
            if (text[i] == '"') {
                var seen = 0
                while (seen < hashes && at(text, i + 1 + seen, end) == '#') seen++
                if (seen == hashes) return type to i + 1 + hashes
            }
            i++
        }
        return type to end
    }

    /** A number's digits, fraction and exponent, and then the rest of its last word. */
    private fun number(text: CharSequence, start: Int, end: Int): Pair<IElementType, Int> {
        // The field of a tuple, as in `pair.0.1`, is one word. After a range's `..` a number is whole.
        if (start >= 1 && text[start - 1] == '.' && !(start >= 2 && text[start - 2] == '.')) {
            return RtTokens.INTEGER_LITERAL to wordEnd(text, start, end)
        }
        val whole = decimalEnd(text, start, end)
        val afterWhole = at(text, whole, end)
        val hasFraction = afterWhole == '.' && isDigit(at(text, whole + 1, end))
        val digitsEnd = if (hasFraction) decimalEnd(text, whole + 1, end) else whole
        val later = at(text, whole + 1, end)
        if (afterWhole == '.' && later != '.' && !isWordChar(later)) return RtTokens.FLOAT_LITERAL to whole + 1
        val exponent = at(text, digitsEnd, end)
        val sign = at(text, digitsEnd + 1, end)
        if ((exponent == 'e' || exponent == 'E') && (sign == '+' || sign == '-')) {
            return RtTokens.FLOAT_LITERAL to wordEnd(text, digitsEnd + 2, end)
        }
        val tokenEnd = wordEnd(text, digitsEnd, end)
        return (if (hasFraction || isFloatWord(text, start, whole, tokenEnd)) RtTokens.FLOAT_LITERAL else RtTokens.INTEGER_LITERAL) to tokenEnd
    }

    /** Whether a number with no point is a float: `1e3`, `1f32`, `2E10f64`. */
    private fun isFloatWord(text: CharSequence, start: Int, whole: Int, end: Int): Boolean {
        if (whole == end) return false
        val radix = if (whole - start == 1 && text[start] == '0') text[whole] else ' '
        if (radix == 'x' || radix == 'o' || radix == 'b') return false
        val suffix = text[whole]
        if (suffix == 'f') return true
        if (suffix != 'e' && suffix != 'E') return false
        var i = whole + 1
        while (i < end && text[i] == '_') i++
        return i < end && isDigit(text[i])
    }
}
