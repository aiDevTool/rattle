package ai.dev.tools.rattle.ide.editing

import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.lang.ASTNode
import com.intellij.lang.surroundWith.SurroundDescriptor
import com.intellij.lang.surroundWith.Surrounder
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.codeStyle.CodeStyleManager

/** Surround With for the statements of a body: the selection has to hold whole statements of one body. */
class RattleStatementsSurroundDescriptor : SurroundDescriptor {
    override fun getElementsToSurround(file: PsiFile, startOffset: Int, endOffset: Int): Array<PsiElement> {
        val (start, end) = RattleSurround.trimmed(file, startOffset, endOffset) ?: return PsiElement.EMPTY_ARRAY
        val first = file.node.findLeafElementAt(start) ?: return PsiElement.EMPTY_ARRAY
        val last = file.node.findLeafElementAt(end - 1) ?: return PsiElement.EMPTY_ARRAY
        var body: ASTNode? = first.treeParent
        while (body != null && !(body.elementType === RtElementTypes.BLOCK && body.textRange.contains(TextRange(start, end)))) {
            body = body.treeParent
        }
        if (body == null) return PsiElement.EMPTY_ARRAY
        val from = RattleSurround.childWith(body, first) ?: return PsiElement.EMPTY_ARRAY
        val to = RattleSurround.childWith(body, last) ?: return PsiElement.EMPTY_ARRAY
        if (from.firstChildNode == null || to.firstChildNode == null) return PsiElement.EMPTY_ARRAY
        if (from.startOffset != start || to.textRange.endOffset != end) return PsiElement.EMPTY_ARRAY
        val statements = ArrayList<PsiElement>()
        var node: ASTNode? = from
        while (node != null) {
            if (node.elementType !== TokenType.WHITE_SPACE) statements.add(node.psi)
            if (node === to) break
            node = node.treeNext
        }
        return statements.toTypedArray()
    }

    override fun getSurrounders(): Array<Surrounder> = SURROUNDERS

    override fun isExclusive(): Boolean = false

    private companion object {
        val SURROUNDERS: Array<Surrounder> = arrayOf(
            RattleStatementsSurrounder("if { }", "if ", needsCondition = true),
            RattleStatementsSurrounder("while { }", "while ", needsCondition = true),
            RattleStatementsSurrounder("loop { }", "loop", needsCondition = false),
            RattleStatementsSurrounder("unsafe { }", "unsafe", needsCondition = false),
            RattleStatementsSurrounder("{ }", "", needsCondition = false),
        )
    }
}

/** Surround With for an expression: the selection has to be one whole expression. */
class RattleExpressionSurroundDescriptor : SurroundDescriptor {
    override fun getElementsToSurround(file: PsiFile, startOffset: Int, endOffset: Int): Array<PsiElement> {
        val (start, end) = RattleSurround.trimmed(file, startOffset, endOffset) ?: return PsiElement.EMPTY_ARRAY
        var node: ASTNode? = file.node.findLeafElementAt(start)
        while (node != null && node.startOffset == start && node.textRange.endOffset <= end) {
            if (node.textRange.endOffset == end && node.elementType in RtElementTypes.EXPRESSIONS) return arrayOf(node.psi)
            node = node.treeParent
        }
        return PsiElement.EMPTY_ARRAY
    }

    override fun getSurrounders(): Array<Surrounder> = SURROUNDERS

    override fun isExclusive(): Boolean = false

    private companion object {
        val SURROUNDERS: Array<Surrounder> = arrayOf(
            RattleExpressionSurrounder("(expr)", "(", ")"),
            RattleExpressionSurrounder("!(expr)", "!(", ")"),
            RattleExpressionSurrounder("Some(expr)", "Some(", ")"),
            RattleExpressionSurrounder("Ok(expr)", "Ok(", ")"),
            RattleExpressionSurrounder("Err(expr)", "Err(", ")"),
        )
    }
}

/** Puts statements into a block with [head] before it; the caret goes to the condition if there is one. */
class RattleStatementsSurrounder(
    private val description: String,
    private val head: String,
    private val needsCondition: Boolean,
) : Surrounder {
    @Suppress("DialogTitleCapitalization")
    override fun getTemplateDescription(): String = description

    override fun isApplicable(elements: Array<out PsiElement>): Boolean =
        elements.isNotEmpty() && elements.all { it.parent?.node?.elementType === RtElementTypes.BLOCK }

    override fun surroundElements(project: Project, editor: Editor, elements: Array<out PsiElement>): TextRange? {
        if (elements.isEmpty()) return null
        val file = elements[0].containingFile as? RtFile ?: return null
        val document = editor.document
        val start = elements.first().textRange.startOffset
        val end = elements.last().textRange.endOffset
        val opening = when {
            head.isEmpty() -> "{"
            needsCondition -> "$head {"
            else -> "$head {"
        }
        val text = opening + "\n" + document.charsSequence.subSequence(start, end) + "\n}"
        val manager = PsiDocumentManager.getInstance(project)
        manager.doPostponedOperationsAndUnblockDocument(document)
        document.replaceString(start, end, text)
        val caret = document.createRangeMarker(start + head.length, start + head.length)
        val whole = document.createRangeMarker(start, start + text.length)
        manager.commitDocument(document)
        CodeStyleManager.getInstance(project).adjustLineIndent(file, TextRange(whole.startOffset, whole.endOffset))
        val at = if (needsCondition) caret.startOffset else whole.endOffset
        caret.dispose()
        whole.dispose()
        return TextRange.from(at, 0)
    }
}

/** Puts an expression between [before] and [after]. */
class RattleExpressionSurrounder(
    private val description: String,
    private val before: String,
    private val after: String,
) : Surrounder {
    @Suppress("DialogTitleCapitalization")
    override fun getTemplateDescription(): String = description

    override fun isApplicable(elements: Array<out PsiElement>): Boolean =
        elements.size == 1 && elements[0].node?.elementType in RtElementTypes.EXPRESSIONS

    override fun surroundElements(project: Project, editor: Editor, elements: Array<out PsiElement>): TextRange? {
        val range = elements.singleOrNull()?.textRange ?: return null
        val document = editor.document
        PsiDocumentManager.getInstance(project).doPostponedOperationsAndUnblockDocument(document)
        document.insertString(range.endOffset, after)
        document.insertString(range.startOffset, before)
        return TextRange.from(range.endOffset + before.length + after.length, 0)
    }
}

internal object RattleSurround {
    /** A selection without the spaces at its ends, if something is left of it in a Rattle file. */
    fun trimmed(file: PsiFile, startOffset: Int, endOffset: Int): Pair<Int, Int>? {
        if (file !is RtFile) return null
        val text = file.viewProvider.contents
        var start = startOffset.coerceIn(0, text.length)
        var end = endOffset.coerceIn(start, text.length)
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        return if (start < end) start to end else null
    }

    fun childWith(parent: ASTNode, leaf: ASTNode): ASTNode? {
        var node = leaf
        while (node.treeParent != null && node.treeParent !== parent) node = node.treeParent
        return node.takeIf { it.treeParent === parent }
    }
}
