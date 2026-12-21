package ai.dev.tools.rattle.testutil

import com.intellij.lexer.Lexer
import com.intellij.psi.tree.IElementType

data class Lexeme(val type: IElementType, val text: String, val start: Int, val state: Int) {
    override fun toString(): String = "$type '${text.replace("\n", "\\n")}'"
}

fun Lexer.lexemes(text: CharSequence, from: Int = 0, state: Int = 0): List<Lexeme> {
    val found = ArrayList<Lexeme>()
    start(text, from, text.length, state)
    while (true) {
        val type = tokenType ?: break
        check(tokenEnd > tokenStart) { "an empty token $type at $tokenStart" }
        check(tokenStart == (found.lastOrNull()?.let { it.start + it.text.length } ?: from)) {
            "a gap before the token at $tokenStart"
        }
        found += Lexeme(type, text.subSequence(tokenStart, tokenEnd).toString(), tokenStart, this.state)
        advance()
    }
    check((found.lastOrNull()?.let { it.start + it.text.length } ?: from) == text.length) { "the tokens stop early" }
    return found
}

/** The tokens that are no white space, each as `TYPE 'text'` on a line of its own. */
fun Lexer.dump(text: CharSequence, skip: (IElementType) -> Boolean): String =
    lexemes(text).filterNot { skip(it.type) }.joinToString("\n")
