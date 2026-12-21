package ai.dev.tools.rattle.ide.folding

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtUseItem
import com.intellij.lang.ASTNode
import com.intellij.lang.folding.CustomFoldingBuilder
import com.intellij.lang.folding.FoldingDescriptor
import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.tree.TokenSet

/** Folds blocks, the bodies of items, long comments, runs of imports and the AnTT text of a clause. */
class RattleFoldingBuilder : CustomFoldingBuilder(), DumbAware {
    override fun buildLanguageFoldRegions(
        descriptors: MutableList<FoldingDescriptor>,
        root: PsiElement,
        document: Document,
        quick: Boolean,
    ) {
        val seenComments = HashSet<PsiElement>()
        val seenUses = HashSet<PsiElement>()
        fun visit(element: PsiElement) {
            val node = element.node
            val type = node.elementType
            when {
                BRACED.contains(type) -> foldIfSeveralLines(descriptors, node, document)
                type === RtTokens.BLOCK_COMMENT || type === RtTokens.OUTER_BLOCK_DOC || type === RtTokens.INNER_BLOCK_DOC ->
                    foldIfSeveralLines(descriptors, node, document)
                LINE_COMMENTS.contains(type) && seenComments.add(element) -> {
                    val last = lastOfRun(element, seenComments) { LINE_COMMENTS.contains(it.node.elementType) }
                    foldRun(descriptors, element, last, document)
                }
                element is RtUseItem && seenUses.add(element) -> {
                    val last = lastOfRun(element, seenUses) { it is RtUseItem }
                    if (last !== element) {
                        // Leave `use ` in sight, as the imports of other languages fold.
                        val start = element.textRange.startOffset + element.text.indexOf("use") + 4
                        val range = TextRange(start, last.textRange.endOffset)
                        if (range.length > 0) descriptors += FoldingDescriptor(node, range)
                    }
                }
            }
            var child = element.firstChild
            while (child != null) {
                visit(child)
                child = child.nextSibling
            }
        }
        visit(root)
    }

    private fun foldIfSeveralLines(descriptors: MutableList<FoldingDescriptor>, node: ASTNode, document: Document) {
        val range = node.textRange
        if (range.length < 2) return
        if (document.getLineNumber(range.startOffset) == document.getLineNumber(range.endOffset)) return
        descriptors += FoldingDescriptor(node, range)
    }

    /** The last of the siblings like [first] that follow it with nothing but white space between. */
    private fun lastOfRun(first: PsiElement, seen: MutableSet<PsiElement>, belongs: (PsiElement) -> Boolean): PsiElement {
        var last = first
        var next = first.nextSibling
        while (next != null) {
            if (next is PsiWhiteSpace) {
                if (next.text.count { it == '\n' } > 1) break
            } else if (belongs(next)) {
                last = next
                seen += next
            } else {
                break
            }
            next = next.nextSibling
        }
        return last
    }

    private fun foldRun(descriptors: MutableList<FoldingDescriptor>, first: PsiElement, last: PsiElement, document: Document) {
        if (first === last) return
        val range = TextRange(first.textRange.startOffset, last.textRange.endOffset)
        if (document.getLineNumber(range.startOffset) == document.getLineNumber(range.endOffset)) return
        descriptors += FoldingDescriptor(first.node, range)
    }

    override fun getLanguagePlaceholderText(node: ASTNode, range: TextRange): String {
        val type = node.elementType
        return when {
            type === RtElementTypes.ANTT_BLOCK -> "{ … }"
            type === RtElementTypes.TOKEN_TREE -> when (node.firstChildNode?.elementType) {
                RtTokens.LPAREN -> "(...)"
                RtTokens.LBRACKET -> "[...]"
                else -> "{...}"
            }
            BRACED.contains(type) -> "{...}"
            node.psi is RtUseItem -> "..."
            node.psi is PsiComment -> {
                val text = node.text
                when {
                    text.startsWith("/**") -> "/** ... */"
                    text.startsWith("/*!") -> "/*! ... */"
                    text.startsWith("/*") -> "/* ... */"
                    text.startsWith("///") -> "/// ..."
                    text.startsWith("//!") -> "//! ..."
                    else -> "// ..."
                }
            }
            else -> "..."
        }
    }

    override fun isRegionCollapsedByDefault(node: ASTNode): Boolean = node.psi is RtUseItem

    companion object {
        private val BRACED = TokenSet.create(
            RtElementTypes.BLOCK, RtElementTypes.MEMBERS, RtElementTypes.NAMED_FIELDS, RtElementTypes.ENUM_BODY,
            RtElementTypes.MATCH_BODY, RtElementTypes.STRUCT_LITERAL_BODY, RtElementTypes.USE_GROUP,
            RtElementTypes.TOKEN_TREE, RtElementTypes.ANTT_BLOCK,
        )
        private val LINE_COMMENTS = TokenSet.create(RtTokens.LINE_COMMENT, RtTokens.OUTER_LINE_DOC, RtTokens.INNER_LINE_DOC)
    }
}
