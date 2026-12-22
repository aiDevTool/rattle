package ai.dev.tools.rattle.ide.editing

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.codeInsight.editorActions.ExtendWordSelectionHandlerBase
import com.intellij.lang.ASTNode
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

/**
 * The steps of Extend Selection that the tree alone does not give: what a pair of brackets holds without
 * the brackets, a text without its quotes, a member of a body with its whole lines, a comment of several
 * lines, and in a clause's text what a pair of brackets around the caret holds.
 */
class RattleSelectionHandler : ExtendWordSelectionHandlerBase() {
    override fun canSelect(e: PsiElement): Boolean = e.containingFile is RtFile

    override fun select(e: PsiElement, editorText: CharSequence, cursorOffset: Int, editor: Editor): List<TextRange>? {
        val node = e.node ?: return null
        val result = ArrayList<TextRange>()
        held(node, editorText)?.let(result::add)
        val type = node.elementType
        if (type in RtTokens.STRING_LITERALS) quoted(node)?.let(result::add)
        if (type === RtTokens.ANTT_CODE) {
            bracketed(node, cursorOffset, result)
            trimmed(node)?.let(result::add)
        }
        if (type in LINE_COMMENTS) result.add(comment(node))
        val list = node.treeParent
        if (node.firstChildNode != null && (list == null || list.treeParent == null || list.elementType in BODIES)) {
            result.addAll(expandToWholeLine(editorText, withComma(node)))
        }
        return result
    }

    /** What stands between a node's own brackets. */
    private fun held(node: ASTNode, text: CharSequence): TextRange? {
        val open = node.firstChildNode ?: return null
        val close = node.lastChildNode ?: return null
        if (open === close || PAIRS[open.elementType] !== close.elementType) return null
        var start = open.textRange.endOffset
        var end = close.startOffset
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        if (start >= end) return null
        // What has lines of its own is taken with them, as a member's whole line is.
        val lineStart = lineStart(text, start)
        val lineEnd = lineEnd(text, end)
        return if (lineStart >= open.textRange.endOffset && lineEnd <= close.startOffset) TextRange(lineStart, lineEnd) else TextRange(start, end)
    }

    private fun lineStart(text: CharSequence, offset: Int): Int {
        var start = offset
        while (start > 0 && text[start - 1] != '\n') start--
        return start
    }

    /** The offset after the break of the line that [offset] is in. */
    private fun lineEnd(text: CharSequence, offset: Int): Int {
        var end = offset
        while (end < text.length && text[end] != '\n') end++
        return if (end < text.length) end + 1 else end
    }

    private fun trimmed(token: ASTNode): TextRange? {
        val text = token.chars
        var start = 0
        var end = text.length
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        return if (start < end) TextRange(token.startOffset + start, token.startOffset + end) else null
    }

    private fun quoted(literal: ASTNode): TextRange? {
        val text = literal.chars
        val first = text.indexOf('"')
        val last = text.lastIndexOf('"')
        if (first < 0 || last <= first + 1) return null
        return TextRange(literal.startOffset + first + 1, literal.startOffset + last)
    }

    /** In a clause's text the tree has no brackets, so they are paired here. */
    private fun bracketed(code: ASTNode, cursor: Int, result: MutableList<TextRange>) {
        val text = code.chars
        val at = cursor - code.startOffset
        if (at < 0 || at > text.length) return
        val opened = ArrayList<Int>()
        for (index in text.indices) {
            val c = text[index]
            if (c in OPENING) {
                opened.add(index)
            } else if (c in CLOSING && opened.isNotEmpty()) {
                val open = opened.removeAt(opened.size - 1)
                if (OPENING.indexOf(text[open]) != CLOSING.indexOf(c)) continue
                if (open < at && at <= index) {
                    if (index > open + 1) result.add(TextRange(code.startOffset + open + 1, code.startOffset + index))
                    result.add(TextRange(code.startOffset + open, code.startOffset + index + 1))
                }
            }
        }
    }

    /** The lines of one comment: those of its kind that follow each other. */
    private fun comment(line: ASTNode): TextRange {
        var first = line
        var last = line
        while (true) first = neighbour(first, forward = false) ?: break
        while (true) last = neighbour(last, forward = true) ?: break
        return TextRange(first.startOffset, last.textRange.endOffset)
    }

    private fun neighbour(comment: ASTNode, forward: Boolean): ASTNode? {
        val space = (if (forward) comment.treeNext else comment.treePrev) ?: return null
        if (space.elementType !== TokenType.WHITE_SPACE || space.text.count { it == '\n' } != 1) return null
        val next = if (forward) space.treeNext else space.treePrev
        return next?.takeIf { it.elementType === comment.elementType }
    }

    private fun withComma(member: ASTNode): TextRange {
        var next = member.treeNext
        while (next != null && next.elementType === TokenType.WHITE_SPACE && !next.textContains('\n')) next = next.treeNext
        return if (next != null && next.elementType === RtTokens.COMMA) {
            TextRange(member.startOffset, next.textRange.endOffset)
        } else {
            member.textRange
        }
    }

    private companion object {
        val PAIRS: Map<IElementType, IElementType> = mapOf(
            RtTokens.LBRACE to RtTokens.RBRACE,
            RtTokens.LPAREN to RtTokens.RPAREN,
            RtTokens.LBRACKET to RtTokens.RBRACKET,
            RtTokens.LT to RtTokens.GT,
        )

        const val OPENING = "([{⦃⟨«"
        const val CLOSING = ")]}⦄⟩»"

        val LINE_COMMENTS = TokenSet.create(RtTokens.LINE_COMMENT, RtTokens.OUTER_LINE_DOC, RtTokens.INNER_LINE_DOC)

        val BODIES = TokenSet.create(
            RtElementTypes.BLOCK, RtElementTypes.MEMBERS, RtElementTypes.MATCH_BODY, RtElementTypes.NAMED_FIELDS,
            RtElementTypes.ENUM_BODY, RtElementTypes.STRUCT_LITERAL_BODY,
        )
    }
}
