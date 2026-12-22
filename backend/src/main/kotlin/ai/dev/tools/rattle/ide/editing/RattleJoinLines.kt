package ai.dev.tools.rattle.ide.editing

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.codeInsight.editorActions.JoinLinesHandlerDelegate
import com.intellij.codeInsight.editorActions.JoinRawLinesHandlerDelegate
import com.intellij.openapi.editor.Document
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.TokenSet

/**
 * Join Lines where a space between the lines would be wrong: a link of a chain joins what it follows, a
 * bracket joins what it holds, and the comma that ended a list's last line goes.
 *
 *     items            call(          Point {
 *         .iter()          first,         x: 1,
 *                      )              }
 *     items.iter()     call(first)    Point { x: 1 }
 */
class RattleJoinLinesHandler : JoinRawLinesHandlerDelegate {
    override fun tryJoinLines(document: Document, file: PsiFile, start: Int, end: Int): Int = JoinLinesHandlerDelegate.CANNOT_JOIN

    override fun tryJoinRawLines(document: Document, file: PsiFile, start: Int, end: Int): Int {
        if (file !is RtFile || start <= 0 || end >= document.textLength || start > end) return JoinLinesHandlerDelegate.CANNOT_JOIN
        val before = file.node.findLeafElementAt(start - 1) ?: return JoinLinesHandlerDelegate.CANNOT_JOIN
        val after = file.node.findLeafElementAt(end) ?: return JoinLinesHandlerDelegate.CANNOT_JOIN
        // Two lines of one doc comment: the second gives up its `///`.
        if (before.elementType in LINE_DOCS && after.elementType === before.elementType && after.startOffset == end) {
            val text = document.charsSequence
            var rest = end + 3
            while (rest < after.textRange.endOffset && text[rest] == ' ') rest++
            return replace(document, start, rest, " ")
        }
        // Each has to be a whole token of the code: not a part of a comment, a text or a macro's tokens.
        if (before.textRange.endOffset != start || after.startOffset != end) return JoinLinesHandlerDelegate.CANNOT_JOIN
        val first = before.elementType
        val second = after.elementType
        return when {
            second in LINKS && first !in RtTokens.COMMENTS -> replace(document, start, end, "")
            first in OPENERS && second in CLOSERS -> replace(document, start, end, "")
            first in OPENERS -> replace(document, start, end, "")
            second in CLOSERS && first === RtTokens.COMMA -> replace(document, start - 1, end, "")
            second in CLOSERS -> replace(document, start, end, "")
            second === RtTokens.RBRACE && first === RtTokens.COMMA && before.treeParent === after.treeParent ->
                replace(document, start - 1, end, " ")
            else -> JoinLinesHandlerDelegate.CANNOT_JOIN
        }
    }

    private fun replace(document: Document, start: Int, end: Int, text: String): Int {
        document.replaceString(start, end, text)
        return start
    }

    private companion object {
        val LINE_DOCS = TokenSet.create(RtTokens.OUTER_LINE_DOC, RtTokens.INNER_LINE_DOC)
        val LINKS = TokenSet.create(RtTokens.DOT, RtTokens.QUESTION)
        val OPENERS = TokenSet.create(RtTokens.LPAREN, RtTokens.LBRACKET)
        val CLOSERS = TokenSet.create(RtTokens.RPAREN, RtTokens.RBRACKET)
    }
}
