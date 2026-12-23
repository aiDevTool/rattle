package ai.dev.tools.rattle.ide.editing

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.codeInsight.editorActions.smartEnter.SmartEnterProcessor
import com.intellij.lang.ASTNode
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile

/**
 * Complete Statement: closes the brackets of the caret's line, and then gives a head such as `if c` or
 * `fn f()` its braces, a statement its `;`, and an arm or a field its `,`.
 */
class RattleSmartEnterProcessor : SmartEnterProcessor() {
    private val heads = setOf(
        RtTokens.IF, RtTokens.WHILE, RtTokens.FOR, RtTokens.LOOP, RtTokens.MATCH, RtTokens.FN, RtTokens.IMPL, RtTokens.TRAIT,
        RtTokens.ENUM, RtTokens.STRUCT, RtTokens.ELSE,
    )

    private val lines = setOf(RtTokens.USE, RtTokens.CONST, RtTokens.STATIC, RtTokens.TYPE, RtTokens.MOD, RtTokens.LET)

    private val prefixes = setOf(RtTokens.PUB, RtTokens.CONST, RtTokens.UNSAFE, RtTokens.ASYNC, RtTokens.RBRACE, RtTokens.EXTERN)

    private val complete = setOf(RtTokens.SEMICOLON, RtTokens.LBRACE, RtTokens.RBRACE, RtTokens.COMMA)

    private val commaLists = setOf(
        RtElementTypes.MATCH_BODY, RtElementTypes.NAMED_FIELDS, RtElementTypes.STRUCT_LITERAL_BODY, RtElementTypes.ENUM_BODY,
    )

    override fun process(project: Project, editor: Editor, file: PsiFile): Boolean {
        if (file !is RtFile) return false
        commit(editor)
        val document = editor.document
        val line = document.getLineNumber(editor.caretModel.offset)
        val start = document.getLineStartOffset(line)
        val end = document.getLineEndOffset(line)
        val tokens = ArrayList<ASTNode>()
        var leaf = file.findElementAt(start)?.node
        while (leaf != null && leaf.startOffset < end) {
            val type = leaf.elementType
            if (leaf.startOffset >= start && type !== RtTokens.WHITE_SPACE && type !in RtTokens.COMMENTS) tokens += leaf
            leaf = com.intellij.psi.impl.source.tree.TreeUtil.nextLeaf(leaf)
        }
        if (tokens.isEmpty()) return false
        val last = tokens.last()
        // A token that goes on below, as a text of several lines, is not this line's to end.
        if (last.textRange.endOffset > end) return false

        val open = ArrayList<Char>()
        for (token in tokens) {
            when (token.elementType) {
                RtTokens.LPAREN -> open += ')'
                RtTokens.LBRACKET -> open += ']'
                RtTokens.RPAREN, RtTokens.RBRACKET -> if (open.isNotEmpty()) open.removeAt(open.size - 1)
            }
        }
        val closers = open.reversed().joinToString("")

        val head = tokens.firstOrNull { it.elementType !in prefixes && it.elementType !== RtTokens.STRING_LITERAL }
        val indent = document.charsSequence.subSequence(start, tokens.first().startOffset).toString()
        val at = last.textRange.endOffset
        val lastType = last.elementType
        var holder: ASTNode? = last.treeParent
        while (holder != null && holder.elementType !in commaLists && holder.elementType !== RtElementTypes.BLOCK &&
            holder.elementType !== RtElementTypes.MEMBERS && holder.treeParent != null
        ) {
            holder = holder.treeParent
        }
        val inTrait = holder?.elementType === RtElementTypes.MEMBERS && holder.treeParent?.elementType === RtElementTypes.TRAIT_ITEM
        val wantsBlock = head != null && head.elementType in heads && !(head.elementType === RtTokens.FN && inTrait) ||
            head?.elementType === RtTokens.UNSAFE && tokens.size == 1

        if (lastType !in complete || closers.isNotEmpty()) {
            if (wantsBlock && lastType !== RtTokens.SEMICOLON) {
                val block = closers + " {\n" + indent + "    \n" + indent + "}"
                document.insertString(at, block)
                editor.caretModel.moveToOffset(at + closers.length + 3 + indent.length + 4)
                return true
            }
            val mark = when {
                lastType in complete -> ""
                holder?.elementType in commaLists -> ","
                holder?.elementType === RtElementTypes.BLOCK -> ";"
                head != null && (head.elementType in lines || head.elementType === RtTokens.FN) -> ";"
                else -> ""
            }
            if (closers.isEmpty() && mark.isEmpty()) return false
            // The closing brackets go before a mark that the line already ends with.
            val insertAt = if (lastType in complete && lastType !== RtTokens.LBRACE) last.startOffset else at
            document.insertString(insertAt, closers + mark)
            editor.caretModel.moveToOffset(document.getLineEndOffset(line))
            return true
        }
        return false
    }
}
