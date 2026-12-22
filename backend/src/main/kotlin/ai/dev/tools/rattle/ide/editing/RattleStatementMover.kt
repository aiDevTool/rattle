package ai.dev.tools.rattle.ide.editing

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.codeInsight.editorActions.moveUpDown.LineRange
import com.intellij.codeInsight.editorActions.moveUpDown.StatementUpDownMover
import com.intellij.lang.ASTNode
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.impl.source.tree.TreeUtil
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil

/**
 * Move Statement Up and Down. What moves is a whole member of a list: a statement of a body, an item, an
 * arm, a field, a variant, an argument, a clause of a function. It changes places with the member before
 * or after it, and stops at the list's ends.
 */
class RattleStatementMover : StatementUpDownMover() {
    override fun checkAvailable(editor: Editor, file: PsiFile, info: MoveInfo, down: Boolean): Boolean {
        if (file !is RtFile) return false
        val document = editor.document
        val lines = getLineRangeFromSelection(editor)
        if (isBlank(document, lines.startLine) || isBlank(document, lines.endLine - 1)) return false
        val first = leafAt(file, document, lines.startLine, fromStart = true) ?: return false
        var last = leafAt(file, document, lines.endLine - 1, fromStart = false) ?: return false
        while (last.elementType === RtTokens.COMMA && last !== first) last = TreeUtil.prevLeaf(last) ?: return false
        while (last.elementType === TokenType.WHITE_SPACE && last !== first) last = TreeUtil.prevLeaf(last) ?: return false
        if (last.startOffset < first.startOffset) return false

        val found = members(first, last, document) ?: return false
        val moved = withDocs(found.first).first to withDocs(found.second).second
        val beside = (if (down) following(moved.second) else preceding(moved.first))
        info.toMove = LineRange(line(document, moved.first.startOffset), line(document, end(moved.second)) + 1)
        // At the list's end, and next to what shares its line, it stays where it is.
        info.toMove2 = null
        if (beside == null || !isMember(beside)) return true
        val other = withDocs(beside)
        if (!ownsItsLines(other.first, other.second, document)) return true
        val earlier = if (down) moved.second else other.second
        val later = if (down) other.first else moved.first
        if (line(document, end(earlier)) >= line(document, later.startOffset)) return true
        val list = moved.first.treeParent
        if (later.treeParent !== list) return true
        if (list.elementType === RtElementTypes.FUNCTION && beside.elementType !== RtElementTypes.CLAUSE) return true
        val latest = if (down) other.second else moved.second
        if (list.elementType === RtElementTypes.BLOCK && isValue(latest)) return true
        info.toMove2 = LineRange(line(document, other.first.startOffset), line(document, end(other.second)) + 1)
        info.putUserData(NEEDS_COMMA, latest.takeIf { list.elementType in COMMA_LISTS && needsComma(it) })
        return true
    }

    override fun beforeMove(editor: Editor, info: MoveInfo, down: Boolean) {
        // The list's last member may stand without a comma, and now it will not be the last.
        val last = info.getUserData(NEEDS_COMMA) ?: return
        editor.document.insertString(last.textRange.endOffset, ",")
    }

    /** A member with the doc comments that stand above it as its neighbours in the list. */
    private fun withDocs(member: ASTNode): Pair<ASTNode, ASTNode> {
        var start = member
        var end = member
        while (end.elementType in OUTER_DOCS) end = next(end)?.takeIf(::isMember) ?: break
        while (true) start = previous(start)?.takeIf { it.elementType in OUTER_DOCS } ?: break
        return start to end
    }

    /** The first or the last token of a line. */
    private fun leafAt(file: PsiFile, document: Document, line: Int, fromStart: Boolean): ASTNode? {
        val text = document.charsSequence
        var offset = if (fromStart) document.getLineStartOffset(line) else document.getLineEndOffset(line) - 1
        val step = if (fromStart) 1 else -1
        while (offset in 0 until text.length && text[offset].isWhitespace()) offset += step
        return file.node.findLeafElementAt(offset.coerceIn(0, maxOf(0, text.length - 1)))
    }

    /** The members of one list that hold the leaves [first] to [last], if they have their lines to themselves. */
    private fun members(first: ASTNode, last: ASTNode, document: Document): Pair<ASTNode, ASTNode>? {
        var common: ASTNode? = PsiTreeUtil.findCommonParent(first.psi, last.psi)?.node
        while (common != null) {
            val list = common.treeParent
            if (isList(common)) {
                val from = childWith(common, first)
                val to = childWith(common, last)
                if (from != null && to != null && isMember(from) && isMember(to) && ownsItsLines(from, to, document)) {
                    return from to to
                }
            }
            if (list != null && isList(list) && isMember(common) && ownsItsLines(common, common, document)) {
                return common to common
            }
            common = list
        }
        return null
    }

    private fun childWith(list: ASTNode, leaf: ASTNode): ASTNode? {
        var node = leaf
        while (node.treeParent != null && node.treeParent !== list) node = node.treeParent
        return node.takeIf { it.treeParent === list }
    }

    private fun isList(node: ASTNode): Boolean = node.elementType in LISTS || node.treeParent == null

    private fun isMember(node: ASTNode): Boolean {
        val list = node.treeParent ?: return false
        if (list.elementType === RtElementTypes.FUNCTION) return node.elementType === RtElementTypes.CLAUSE
        return node.firstChildNode != null || node.elementType in RtTokens.COMMENTS
    }

    /** Where a member ends with the comma after it. */
    private fun end(member: ASTNode): Int {
        val next = next(member)
        return if (next != null && next.elementType === RtTokens.COMMA) next.textRange.endOffset else member.textRange.endOffset
    }

    private fun ownsItsLines(first: ASTNode, last: ASTNode, document: Document): Boolean {
        val text = document.charsSequence
        val start = first.startOffset
        val lineStart = document.getLineStartOffset(document.getLineNumber(start))
        for (index in lineStart until start) if (!text[index].isWhitespace()) return false
        // After it, only a comment may share the line.
        var after = end(last)
        val lineEnd = document.getLineEndOffset(document.getLineNumber(after))
        while (after < lineEnd && text[after].isWhitespace()) after++
        return after == lineEnd || (after + 1 < lineEnd && text[after] == '/' && text[after + 1] == '/')
    }

    private fun following(member: ASTNode): ASTNode? {
        var node = next(member)
        if (node != null && node.elementType === RtTokens.COMMA) node = next(node)
        return node
    }

    private fun preceding(member: ASTNode): ASTNode? {
        var node = previous(member)
        if (node != null && node.elementType === RtTokens.COMMA) node = previous(node)
        return node
    }

    private fun next(node: ASTNode): ASTNode? {
        var next = node.treeNext
        while (next != null && (next.elementType === TokenType.WHITE_SPACE || next.textLength == 0)) next = next.treeNext
        return next
    }

    private fun previous(node: ASTNode): ASTNode? {
        var previous = node.treePrev
        while (previous != null && (previous.elementType === TokenType.WHITE_SPACE || previous.textLength == 0)) {
            previous = previous.treePrev
        }
        return previous
    }

    /** Whether a body ends with this as its value: it has to stay the last. */
    private fun isValue(member: ASTNode): Boolean {
        val next = next(member)
        if (next == null || next.elementType !== RtTokens.RBRACE) return false
        if (member.elementType in RtTokens.COMMENTS) return false
        val text = member.text.trimEnd()
        return !text.endsWith(';') && !text.endsWith('}')
    }

    private fun needsComma(last: ASTNode): Boolean {
        val next = next(last)
        if (next != null && next.elementType === RtTokens.COMMA) return false
        if (last.elementType in RtTokens.COMMENTS || last.text.trimEnd().endsWith(',')) return false
        // An arm whose value is a block needs none.
        return !(last.elementType === RtElementTypes.MATCH_ARM && last.text.trimEnd().endsWith('}'))
    }

    private fun isBlank(document: Document, line: Int): Boolean {
        if (line < 0 || line >= document.lineCount) return true
        val text = document.charsSequence
        for (index in document.getLineStartOffset(line) until document.getLineEndOffset(line)) {
            if (!text[index].isWhitespace()) return false
        }
        return true
    }

    private fun line(document: Document, offset: Int): Int = document.getLineNumber(offset.coerceIn(0, document.textLength))

    private companion object {
        val NEEDS_COMMA: Key<ASTNode> = Key.create("rattle.move.needs.comma")

        val OUTER_DOCS = TokenSet.create(RtTokens.OUTER_LINE_DOC, RtTokens.OUTER_BLOCK_DOC)

        val COMMA_LISTS = TokenSet.create(
            RtElementTypes.MATCH_BODY, RtElementTypes.NAMED_FIELDS, RtElementTypes.TUPLE_FIELDS, RtElementTypes.ENUM_BODY,
            RtElementTypes.STRUCT_LITERAL_BODY, RtElementTypes.VALUE_ARGUMENT_LIST, RtElementTypes.VALUE_PARAMETER_LIST,
            RtElementTypes.USE_GROUP, RtElementTypes.ARRAY_EXPR, RtElementTypes.TUPLE_EXPR,
            RtElementTypes.TYPE_PARAMETER_LIST, RtElementTypes.TYPE_ARGUMENT_LIST, RtElementTypes.META_ARGS,
            RtElementTypes.TUPLE_TYPE, RtElementTypes.TUPLE_PAT, RtElementTypes.TUPLE_STRUCT_PAT, RtElementTypes.STRUCT_PAT,
            RtElementTypes.SLICE_PAT,
        )

        val LISTS = TokenSet.orSet(
            COMMA_LISTS,
            TokenSet.create(RtElementTypes.BLOCK, RtElementTypes.MEMBERS, RtElementTypes.FUNCTION),
        )
    }
}
