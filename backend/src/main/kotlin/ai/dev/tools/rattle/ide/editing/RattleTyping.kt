package ai.dev.tools.rattle.ide.editing

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.codeInsight.editorActions.BackspaceHandlerDelegate
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.codeInsight.editorActions.smartEnter.SmartEnterProcessor
import com.intellij.lang.ASTNode
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType

/** Where a character is typed, for the brackets that the platform does not pair: it sees a clause's text as one token. */
internal object RattleTyping {
    /** The brackets of AnTT that a clause's text pairs. */
    val CLAUSE_PAIRS = mapOf('(' to ')', '[' to ']', '{' to '}', '⦃' to '⦄')

    private val LISTS = setOf(RtElementTypes.TYPE_ARGUMENT_LIST, RtElementTypes.TYPE_PARAMETER_LIST)

    private fun type(file: PsiFile, offset: Int): IElementType? =
        if (offset < 0) null else file.findElementAt(offset)?.node?.elementType

    /** Whether an offset is in the AnTT text of a clause of a Rattle file, also between the braces of an empty one. */
    fun inClauseText(file: PsiFile, offset: Int): Boolean {
        if (file !is RtFile) return false
        val at = file.findElementAt(offset)?.node
        val before = if (offset > 0) file.findElementAt(offset - 1)?.node else null
        if (at?.elementType === RtTokens.ANTT_CODE && at.startOffset < offset) return true
        if (before?.elementType === RtTokens.ANTT_CODE) return true
        if (at?.elementType === RtTokens.ANTT_CODE) return true
        return at?.elementType === RtTokens.RBRACE && at.treeParent?.elementType === RtElementTypes.ANTT_BLOCK &&
            before?.elementType === RtTokens.LBRACE && before.treeParent === at.treeParent
    }

    /** Whether an offset of an AnTT file is code: no comment and no quoted text. */
    fun inAnttCode(file: PsiFile, offset: Int): Boolean {
        if (file !is AnttFile) return false
        val before = type(file, offset - 1)
        return before !== AnttTokens.TEXT && before !== AnttTokens.BYTE && (before == null || before !in AnttTokens.COMMENTS)
    }

    /** Whether what stands after the caret lets a closing bracket in before it. */
    fun opensBefore(text: CharSequence, offset: Int): Boolean =
        offset >= text.length || text[offset].isWhitespace() || text[offset] in ")]}⦄,;"

    /** Whether `<` after the text before an offset starts type arguments or parameters, and no comparison. */
    fun startsTypeList(file: PsiFile, text: CharSequence, offset: Int): Boolean {
        if (file !is RtFile || offset == 0) return false
        val before = file.findElementAt(offset - 1)?.node ?: return false
        if (text.startsWith("::", offset - 2).takeIf { offset >= 2 } == true) return before.elementType === RtTokens.COLON_COLON
        if (before.elementType === RtTokens.IMPL) return true
        if (before.elementType !== RtTokens.IDENTIFIER && before.elementType !== RtTokens.SELF_TYPE) return false
        if (before.textRange.endOffset != offset) return false
        if (before.text[0].isUpperCase()) return true
        // The name of a function or a type that is being declared.
        var word: ASTNode? = before.treePrev
        while (word != null && word.elementType === RtTokens.WHITE_SPACE) word = word.treePrev
        return word?.elementType === RtTokens.FN || word?.elementType === RtTokens.TYPE ||
            before.treeParent?.elementType === RtElementTypes.PATH && text.startsWith("::", before.startOffset - 2).takeIf { before.startOffset >= 2 } == true
    }

    /** Whether the `>` at an offset closes a list of types. */
    fun closesTypeList(file: PsiFile, offset: Int): Boolean {
        val at = file.findElementAt(offset)?.node ?: return false
        return at.elementType === RtTokens.GT && at.startOffset == offset && at.treeParent?.elementType in LISTS
    }

    /** Whether the brackets of one kind are even in the text of a clause, so that a closing one may be typed over. */
    fun isEven(text: CharSequence, open: Char, close: Char): Boolean = text.count { it == open } == text.count { it == close }

    /** The text of the clause at an offset, or of the line in an AnTT file. */
    fun around(file: PsiFile, text: CharSequence, offset: Int): CharSequence {
        if (file is RtFile) {
            val at = file.findElementAt(offset)?.node?.takeIf { it.elementType === RtTokens.ANTT_CODE }
                ?: (if (offset > 0) file.findElementAt(offset - 1)?.node else null)?.takeIf { it.elementType === RtTokens.ANTT_CODE }
            return at?.chars ?: ""
        }
        var start = offset
        while (start > 0 && text[start - 1] != '\n') start--
        var end = offset
        while (end < text.length && text[end] != '\n') end++
        return text.subSequence(start, end)
    }
}

/**
 * Pairs the brackets in a clause's text, `⦃ ⦄` and `{! !}` in AnTT, and `< >` around types in Rattle, and
 * types over the closing one.
 */
class RattleTypedHandler : TypedHandlerDelegate() {
    override fun beforeCharTyped(c: Char, project: Project, editor: Editor, file: PsiFile, fileType: FileType): Result {
        if (file !is RtFile && file !is AnttFile) return Result.CONTINUE
        if (c !in "([{⦃<>)]⦄!" || editor.selectionModel.hasSelection() || editor.caretModel.caretCount > 1) return Result.CONTINUE
        val document = editor.document
        PsiDocumentManager.getInstance(project).commitDocument(document)
        val offset = editor.caretModel.offset
        val text = document.charsSequence
        val next = if (offset < text.length) text[offset] else null
        val inClause = RattleTyping.inClauseText(file, offset)
        val inAntt = RattleTyping.inAnttCode(file, offset)

        fun pair(close: String, step: Int = 1): Result {
            document.insertString(offset, c + close)
            editor.caretModel.moveToOffset(offset + step)
            return Result.STOP
        }

        fun over(): Result {
            editor.caretModel.moveToOffset(offset + 1)
            return Result.STOP
        }

        when (c) {
            '(', '[', '{' -> if (inClause && RattleTyping.opensBefore(text, offset)) return pair(RattleTyping.CLAUSE_PAIRS.getValue(c).toString())
            '⦃' -> if ((inClause || inAntt) && RattleTyping.opensBefore(text, offset)) return pair("⦄")
            ')', ']', '⦄' -> {
                if (next != c || !(inClause || inAntt && c == '⦄')) return Result.CONTINUE
                val open = RattleTyping.CLAUSE_PAIRS.entries.first { it.value == c }.key
                if (RattleTyping.isEven(RattleTyping.around(file, text, offset), open, c)) return over()
            }
            // A probe: `{! e !}`.
            '!' -> if ((inClause || inAntt) && next == '}' && offset > 0 && text[offset - 1] == '{') return pair("  !", step = 2)
            '<' -> if (!inClause && RattleTyping.startsTypeList(file, text, offset) && (next == null || !(next.isLetterOrDigit() || next in "_<&"))) return pair(">")
            '>' -> if (next == '>' && !inClause && RattleTyping.closesTypeList(file, offset)) return over()
        }
        return Result.CONTINUE
    }
}

/** Deletes the closing bracket of an empty pair with its opening one, where the platform does not. */
class RattleBackspaceHandler : BackspaceHandlerDelegate() {
    override fun beforeCharDeleted(c: Char, file: PsiFile, editor: Editor) {
        editor.putUserData(PAIRED, null)
        if (file !is RtFile && file !is AnttFile) return
        val offset = editor.caretModel.offset
        val text = editor.document.charsSequence
        if (offset >= text.length || offset == 0) return
        val next = text[offset]
        val paired = when (c) {
            '(', '[', '{' -> next == RattleTyping.CLAUSE_PAIRS[c] && RattleTyping.inClauseText(file, offset) &&
                // The braces of the clause itself are the platform's.
                file.findElementAt(offset - 1)?.node?.elementType === RtTokens.ANTT_CODE
            '⦃' -> next == '⦄' && (RattleTyping.inClauseText(file, offset) || RattleTyping.inAnttCode(file, offset))
            '<' -> next == '>' && RattleTyping.closesTypeList(file, offset)
            else -> false
        }
        if (paired) editor.putUserData(PAIRED, true)
    }

    override fun charDeleted(c: Char, file: PsiFile, editor: Editor): Boolean {
        if (editor.getUserData(PAIRED) != true) return false
        editor.putUserData(PAIRED, null)
        val offset = editor.caretModel.offset
        if (offset < editor.document.textLength) editor.document.deleteString(offset, offset + 1)
        return true
    }

    private companion object {
        val PAIRED = Key.create<Boolean>("rattle.backspace.paired")
    }
}

/** Enter in a `///` or a `//!` comment goes on with the comment. */
class RattleDocEnterHandler : EnterHandlerDelegate {
    override fun preprocessEnter(
        file: PsiFile,
        editor: Editor,
        caretOffset: Ref<Int>,
        caretAdvance: Ref<Int>,
        dataContext: DataContext,
        originalHandler: EditorActionHandler?,
    ): EnterHandlerDelegate.Result {
        if (file !is RtFile) return EnterHandlerDelegate.Result.Continue
        val document = editor.document
        PsiDocumentManager.getInstance(file.project).commitDocument(document)
        val offset = caretOffset.get()
        val text = document.charsSequence
        val comment = (if (offset > 0) file.findElementAt(offset - 1)?.node else null) ?: return EnterHandlerDelegate.Result.Continue
        val type = comment.elementType
        if (type !== RtTokens.OUTER_LINE_DOC && type !== RtTokens.INNER_LINE_DOC) return EnterHandlerDelegate.Result.Continue
        // Before the marker's end it is the line that moves, and not the comment that goes on.
        if (offset < comment.startOffset + 3 || offset > comment.textRange.endOffset) return EnterHandlerDelegate.Result.Continue
        var lineStart = comment.startOffset
        while (lineStart > 0 && text[lineStart - 1] != '\n') lineStart--
        val indent = text.subSequence(lineStart, comment.startOffset).toString()
        if (indent.isNotBlank()) return EnterHandlerDelegate.Result.Continue
        var end = offset
        while (end < comment.textRange.endOffset && text[end] == ' ') end++
        val marker = text.subSequence(comment.startOffset, comment.startOffset + 3).toString()
        val inserted = "\n" + indent + marker + " "
        document.replaceString(offset, end, inserted)
        editor.caretModel.moveToOffset(offset + inserted.length)
        return EnterHandlerDelegate.Result.Stop
    }
}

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
