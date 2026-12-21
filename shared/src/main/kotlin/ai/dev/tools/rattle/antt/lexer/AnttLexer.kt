package ai.dev.tools.rattle.antt.lexer

import ai.dev.tools.rattle.lexer.AnttText
import com.intellij.lexer.LexerBase
import com.intellij.psi.tree.IElementType

/**
 * AnTT's lexer. It reads a whole file, or the text of one clause in a Rattle file.
 *
 * A name is any run of characters with no space and no delimiter in it, so `a→b`, `[]` and `x=--y` are
 * names. A reserved word is one only where it stands alone: `M.in` and `in.M` are names.
 *
 * `from`, `instance` and `pattern` are reserved only where they begin a declaration. AnTT's own lexer
 * decides that with its parser, and this one by the rules of `antt/tools/antt_words.py`, which AnTT's
 * tests hold to the lexer's reading.
 */
class AnttLexer : LexerBase() {
    private var buffer: CharSequence = ""
    private var bufferStart = 0
    private var bufferEnd = 0
    private var tokenStart = 0
    private var tokenEnd = 0
    private var tokenType: IElementType? = null

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        // What stands before the first token decides how it is read. A lexer that starts again in the middle
        // of a text is given the whole text, so it can look back.
        bufferStart = if (initialState == IN_THE_MIDDLE) 0 else startOffset
        bufferEnd = endOffset
        tokenStart = startOffset
        tokenEnd = startOffset
        advance()
    }

    /** A token that starts its line is read the same with nothing before it, so the lexer may start again there. */
    override fun getState(): Int =
        if (tokenStart == bufferStart || buffer[tokenStart - 1] == '\n') 0 else IN_THE_MIDDLE

    override fun getTokenType(): IElementType? = tokenType

    override fun getTokenStart(): Int = tokenStart

    override fun getTokenEnd(): Int = tokenEnd

    override fun getBufferSequence(): CharSequence = buffer

    override fun getBufferEnd(): Int = bufferEnd

    override fun advance() {
        tokenStart = tokenEnd
        if (tokenStart >= bufferEnd) {
            tokenType = null
            return
        }
        tokenType = locate()
    }

    private fun at(index: Int): Char = if (index in bufferStart until bufferEnd) buffer[index] else '\u0000'

    private fun isSpace(c: Char): Boolean = c == ' ' || c == '\n' || c == '\t' || c == '\r' || c.isWhitespace()

    private fun isNameChar(c: Char): Boolean = c != '\u0000' && !isSpace(c) && c !in AnttTokens.DELIMITERS

    /** Where the name that starts here ends. An escape, such as `«in»`, is part of it, and only `◌` continues it. */
    private fun nameEnd(start: Int): Int {
        var i = start
        while (i < bufferEnd) {
            val c = buffer[i]
            if (c == '«') {
                var close = i + 1
                while (close < bufferEnd && isNameChar(buffer[close])) close++
                if (close == i + 1 || at(close) != '»') return i
                i = close + 1
                if (at(i) != '◌') return i
            } else if (isNameChar(c)) {
                i++
            } else {
                return i
            }
        }
        return i
    }

    private fun locate(): IElementType {
        val start = tokenStart
        val first = buffer[start]
        val second = at(start + 1)
        if (isSpace(first)) {
            var i = start + 1
            while (i < bufferEnd && isSpace(buffer[i])) i++
            tokenEnd = i
            return AnttTokens.WHITE_SPACE
        }
        if (first == '{' && second == '-') return blockComment()
        if (first == '-' && second == '-' && beginsAWord(start)) {
            var i = start
            while (i < bufferEnd && buffer[i] != '\n') i++
            tokenEnd = i
            return AnttTokens.LINE_COMMENT
        }
        if (first == '"') return text()
        if (first == '{' && second == '!' && at(start - 1) != '.') {
            tokenEnd = start + 2
            return AnttTokens.HOLE_OPEN
        }
        if (first == '!' && second == '}' && closesAHole(start)) {
            tokenEnd = start + 2
            return AnttTokens.HOLE_CLOSE
        }
        if (first == '.' && second == '.') {
            tokenEnd = start + 2
            return AnttTokens.DOT_DOT
        }
        DELIMITER_TOKENS[first]?.let {
            tokenEnd = start + 1
            return it
        }
        if (first == '«' || first == '»') {
            val end = nameEnd(start)
            if (end == start) {
                tokenEnd = start + 1
                return AnttTokens.BAD_CHARACTER
            }
        }
        val standsFree = beginsAWord(start)
        if (standsFree) {
            val literal = AnttText.literalLen(buffer, start, bufferEnd)
            if (literal != 0 && !isNameChar(at(start + literal + 2))) {
                tokenEnd = start + literal + 2
                return AnttTokens.BYTE
            }
        }
        val end = nameEnd(start)
        tokenEnd = end
        if (!standsFree) return AnttTokens.NAME
        val word = buffer.subSequence(start, end).toString()
        if (first == '?') return AnttTokens.HOLE
        if (HEX_BYTE.matches(word)) return AnttTokens.BYTE
        if (word == "package" && at(end) == '.') return AnttTokens.PACKAGE
        if (joinsANextSegment(end)) return AnttTokens.NAME
        AnttTokens.KEYWORDS[word]?.let { return it }
        AnttTokens.SORTS[word]?.let { return it }
        AnttTokens.SIGNS[word]?.let { return it }
        return when {
            word == "pattern" && patternIsAMark(end) -> AnttTokens.PATTERN
            word == "instance" && instanceIsAMark(start, end) -> AnttTokens.INSTANCE
            word == "from" && fromBeginsALine(start, end) -> AnttTokens.FROM
            isNumeral(word) -> AnttTokens.NUMERAL
            else -> AnttTokens.NAME
        }
    }

    /** Whether a word may begin here: not right behind a dot, an escape's opener or another word. */
    private fun beginsAWord(start: Int): Boolean {
        val before = at(start - 1)
        return before == '\u0000' || isSpace(before) || (before in AnttTokens.DELIMITERS && before != '.' && before != '«')
    }

    /** Whether a dot joins the word that ends here to a next segment, as in `in.M`. */
    private fun joinsANextSegment(end: Int): Boolean {
        if (at(end) != '.') return false
        val after = at(end + 1)
        return after == '«' || isNameChar(after)
    }

    private fun closesAHole(start: Int): Boolean {
        val before = at(start - 1)
        return before == '\u0000' || isSpace(before) || before == ')' || before == '}' || before == '!'
    }

    private fun blockComment(): IElementType {
        var depth = 1
        var i = tokenStart + 2
        while (i < bufferEnd && depth > 0) {
            val c = buffer[i]
            val next = at(i + 1)
            if (c == '{' && next == '-') {
                depth++
                i += 2
            } else if (c == '-' && next == '}') {
                depth--
                i += 2
            } else {
                i++
            }
        }
        tokenEnd = i
        return AnttTokens.BLOCK_COMMENT
    }

    /** A text ends at its quote, or with its line. */
    private fun text(): IElementType {
        var i = tokenStart + 1
        while (i < bufferEnd) {
            val c = buffer[i]
            if (c == '\n') break
            if (c == '"') {
                i++
                break
            }
            i += if (c == '\\' && at(i + 1) != '\n' && i + 1 < bufferEnd) 2 else 1
        }
        tokenEnd = i
        return AnttTokens.TEXT
    }

    private fun skipSpaces(from: Int): Int {
        var i = from
        while (i < bufferEnd && (buffer[i] == ' ' || buffer[i] == '\t')) i++
        return i
    }

    /** The word that starts at [from], if one does, with reserved punctuation such as `:` among the words. */
    private fun wordAt(from: Int): String? {
        if (from >= bufferEnd) return null
        val end = nameEnd(from)
        return if (end > from) buffer.subSequence(from, end).toString() else null
    }

    /** `pattern` is a mark where `abbrev` follows, perhaps after `unfoldable`. */
    private fun patternIsAMark(end: Int): Boolean {
        var at = skipSpaces(end)
        if (at == end) return false
        var word = wordAt(at) ?: return false
        if (word == "unfoldable") {
            val next = skipSpaces(at + word.length)
            if (next == at + word.length) return false
            at = next
            word = wordAt(at) ?: return false
        }
        return word == "abbrev" && isSpace(at(at + word.length))
    }

    /** `instance` is a mark at the start of a line, before another mark or a signature, and after `let`. */
    private fun instanceIsAMark(start: Int, end: Int): Boolean {
        val next = skipSpaces(end)
        if (next == end) return false
        val word = wordAt(next)
        if (start >= bufferStart + 4 && buffer.subSequence(start - 4, start).toString() == "let ") {
            return word != ":" && word != "="
        }
        if (!startsItsLine(start) || word == null) return false
        val wordEnd = next + word.length
        if (word == "pattern") return patternIsAMark(wordEnd)
        if (word in AnttTokens.MARKS && word in AnttTokens.KEYWORDS) return isSpace(at(wordEnd))
        if (word in AnttTokens.RESERVED_WORDS) return false
        // A signature: a name, perhaps its levels in braces, and a colon.
        var at = skipSpaces(wordEnd)
        if (at(at) == '{') {
            while (at < bufferEnd && buffer[at] != '}' && buffer[at] != '\n') at++
            if (at(at) != '}') return false
            at = skipSpaces(at + 1)
        }
        return wordAt(at) == ":"
    }

    private fun startsItsLine(start: Int): Boolean {
        var i = start - 1
        while (i >= bufferStart && (buffer[i] == ' ' || buffer[i] == '\t')) i--
        return i < bufferStart || buffer[i] == '\n'
    }

    /** `from` begins a line `from a.b use c`. It is a name wherever no `use` follows it. */
    private fun fromBeginsALine(start: Int, end: Int): Boolean {
        var i = start - 1
        while (i >= bufferStart && isSpace(buffer[i]) && buffer[i] != '\n') i--
        val opensItsItem = i < bufferStart || buffer[i] == '\n' || buffer[i] == '{' || followsAMark(start)
        if (!opensItsItem) return false
        // The words up to `use`, outside every bracket.
        var depth = 0
        var at = end
        while (at < bufferEnd) {
            val c = buffer[at]
            when {
                c == '\n' || c == '"' -> return false
                c == ' ' || c == '\t' -> at++
                c == '(' || c == '{' || c == '⦃' -> { depth++; at++ }
                c == ')' || c == '}' || c == '⦄' -> { if (depth == 0) return false; depth--; at++ }
                c == ';' -> { if (depth == 0) return false; at++ }
                c in AnttTokens.DELIMITERS -> at++
                else -> {
                    val word = wordAt(at) ?: return false
                    if (word.startsWith("--") && beginsAWord(at)) return false
                    if (depth == 0 && beginsAWord(at) && !joinsANextSegment(at + word.length)) {
                        when (word) {
                            "use" -> return true
                            ":", "=", "open", "]" -> return false
                        }
                    }
                    if (word == "[") depth++ else if (word == "]") depth--
                    at += word.length
                }
            }
        }
        return false
    }

    private fun followsAMark(start: Int): Boolean {
        if (at(start - 1) != ' ') return false
        var i = start - 1
        while (i > bufferStart && isNameChar(buffer[i - 1])) i--
        return buffer.subSequence(i, start - 1).toString() in AnttTokens.MARKS
    }

    companion object {
        private const val IN_THE_MIDDLE = 1

        private val DELIMITER_TOKENS: Map<Char, IElementType> = mapOf(
            '(' to AnttTokens.LPAREN,
            ')' to AnttTokens.RPAREN,
            '{' to AnttTokens.LBRACE,
            '}' to AnttTokens.RBRACE,
            '⦃' to AnttTokens.LINSTANCE,
            '⦄' to AnttTokens.RINSTANCE,
            ',' to AnttTokens.COMMA,
            ';' to AnttTokens.SEMICOLON,
            '.' to AnttTokens.DOT,
            '@' to AnttTokens.AT,
        )

        private val NUMERAL = Regex("0x[0-9a-fA-F]+(_[0-9a-fA-F]+)*|0o[0-7]+(_[0-7]+)*|0b[01]+(_[01]+)*|[0-9]+(_[0-9]+)*")

        /** The one byte with no delimiter in it, so it is read as a word. */
        private val HEX_BYTE = Regex("b'\\\\x[0-9a-fA-F]{2}'")

        fun isNumeral(word: String): Boolean = word[0] in '0'..'9' && NUMERAL.matches(word)
    }
}
