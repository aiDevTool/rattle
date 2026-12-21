package ai.dev.tools.rattle.lexer

/**
 * Where a piece of AnTT text ends, after `compiler/syntax/specs/AnttText.antt`.
 *
 * Braces don't count in what AnTT reads as a comment, a string, a byte or an escaped name.
 */
object AnttText {
    private const val GAP = 0
    private const val WORD = 1
    private const val LINE_COMMENT = 2
    private const val IN_STRING = 3
    private const val ESCAPED_NAME = 4
    private const val BLOCK_COMMENT = 5 // and above: BLOCK_COMMENT + the number of comments around this one

    private const val WORD_ENDS = " \n(){}.;,@\"«»⦃⦄"

    private fun at(text: CharSequence, index: Int, end: Int): Char = if (index < end) text[index] else '\u0000'

    private fun isPlainByte(c: Char): Boolean = c in ' '..'~' && c != '\'' && c != '\\'

    private fun isEscape(first: Char, second: Char): Boolean = first == '\\' && second in "\\\"'nrt0"

    private fun closesLiteral(text: CharSequence, index: Int, end: Int): Boolean =
        at(text, index, end) == '\'' && at(text, index + 1, end) in WORD_ENDS

    /**
     * How many characters lie between a byte's `b` and its closing quote. It is 0 if no such word starts
     * here, since any other `b'` starts a name.
     */
    fun literalLen(text: CharSequence, start: Int, end: Int): Int {
        if (at(text, start, end) != 'b' || at(text, start + 1, end) != '\'') return 0
        val third = at(text, start + 2, end)
        return when {
            isPlainByte(third) && closesLiteral(text, start + 3, end) -> 2
            isEscape(third, at(text, start + 3, end)) && closesLiteral(text, start + 4, end) -> 3
            else -> 0
        }
    }

    /**
     * The index past the brace that closes the one before [start], or -1 if none does before [end].
     */
    fun close(text: CharSequence, start: Int, end: Int): Int {
        var mode = GAP
        var depth = 1
        var index = start
        while (index < end) {
            val first = text[index]
            val second = at(text, index + 1, end)
            val third = at(text, index + 2, end)
            val isCode = mode == GAP || mode == WORD
            if (isCode && first == '}') {
                if (depth == 1) return index + 1
                depth--
            } else if (isCode && first == '{' && second != '-') {
                depth++
            }
            var extra = 0
            when {
                mode >= BLOCK_COMMENT -> when {
                    first == '{' && second == '-' -> { mode++; extra = 1 }
                    first == '-' && second == '}' -> { mode = if (mode == BLOCK_COMMENT) GAP else mode - 1; extra = 1 }
                }
                mode == LINE_COMMENT -> if (first == '\n') mode = GAP
                mode == IN_STRING -> when {
                    first == '\n' || first == '"' -> mode = GAP
                    first == '\\' && second != '\n' -> extra = 1
                }
                mode == ESCAPED_NAME -> if (first == '\n' || first == '»') mode = GAP
                else -> {
                    val literal = if (mode == GAP) literalLen(text, index, end) else 0
                    when {
                        mode == GAP && first == '-' && second == '-' -> mode = LINE_COMMENT
                        literal != 0 -> { mode = WORD; extra = literal }
                        first == '{' && second == '-' -> { mode = BLOCK_COMMENT; extra = 1 }
                        first == '"' -> mode = IN_STRING
                        first == '«' -> mode = ESCAPED_NAME
                        first == '⦃' || first == '⦄' -> mode = GAP
                        first == '.' && second == 'b' && third == '\'' -> mode = WORD
                        first in " \n(){}.;,@" -> mode = GAP
                        else -> mode = WORD
                    }
                }
            }
            index += 1 + extra
        }
        return -1
    }
}
