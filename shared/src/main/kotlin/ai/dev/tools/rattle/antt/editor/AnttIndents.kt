package ai.dev.tools.rattle.antt.editor

import ai.dev.tools.rattle.antt.lexer.AnttLexer
import ai.dev.tools.rattle.antt.lexer.AnttTokens
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

/**
 * Where the line after a line of AnTT begins. AnTT reads its blocks by their columns, and its libraries
 * are written one way:
 *
 *     twice : ℕ → ℕ              a signature or a definition goes on four columns further
 *     twice n =
 *         n + n
 *
 *     data Flow : Type 0 where   a block's members stand two columns further, and so does
 *       stop : Flow              what an open bracket or a binder's dot leaves for the next line
 *
 *     let step =                 the value of a `let` too
 *       f x in
 */
object AnttIndents {
    const val BLOCK = 2
    const val CONTINUATION = 4

    /** How much further than [line] the line after it begins; [line] is the text up to its break. */
    fun after(line: String): Int {
        var first: IElementType? = null
        var last: IElementType? = null
        var lastText = ""
        val lexer = AnttLexer()
        lexer.start(line, 0, line.length, 0)
        while (true) {
            val type = lexer.tokenType ?: break
            if (type !== TokenType.WHITE_SPACE && type !in AnttTokens.COMMENTS) {
                if (first == null) first = type
                last = type
                lastText = line.substring(lexer.tokenStart, lexer.tokenEnd)
            }
            lexer.advance()
        }
        val inCase = first === AnttTokens.BAR
        return when {
            last == null -> 0
            last === AnttTokens.WHERE || last === AnttTokens.DO -> BLOCK
            last === AnttTokens.LBRACE || last === AnttTokens.LBRACK || last === AnttTokens.LINSTANCE -> BLOCK
            last === AnttTokens.COLON || last === AnttTokens.MAPS_TO || last === AnttTokens.USE -> CONTINUATION
            last === AnttTokens.EQ -> if (first === AnttTokens.LET) BLOCK else CONTINUATION
            last === AnttTokens.LPAREN -> if (inCase) CONTINUATION else BLOCK
            // A binder: `λ x y.`, or `i.` after a case's arrow.
            last === AnttTokens.DOT || (last === AnttTokens.NAME && lastText.length > 1 && lastText.endsWith('.')) ->
                if (inCase) CONTINUATION else BLOCK
            else -> 0
        }
    }

    /**
     * The column at which the line after line [index] begins; [line] gives a line's text by its number.
     * A header that took several lines ends in a `where` four columns further, and its members stand by
     * the header's first line:
     *
     *     mod _ {A : Type 0}
     *         (f : A → A) where
     *       twice : A → A
     */
    fun below(index: Int, line: (Int) -> CharSequence): Int {
        var above = index
        while (above >= 0 && line(above).isBlank()) above--
        if (above < 0) return 0
        val text = line(above).toString()
        val column = of(text)
        val further = after(text)
        if (further == BLOCK && text.trimEnd().endsWith("where")) {
            var header = above - 1
            while (header >= 0 && (line(header).isBlank() || of(line(header)) >= column)) header--
            if (header >= 0 && column - of(line(header)) == CONTINUATION && after(line(header).toString()) == 0) {
                return of(line(header)) + BLOCK
            }
        }
        return column + further
    }

    /** The number of spaces that [line] begins with. */
    fun of(line: CharSequence): Int {
        var count = 0
        while (count < line.length && line[count] == ' ') count++
        return count
    }
}
