package ai.dev.tools.rattle.ide.templates

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.TemplateContextType
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType

/** Where in a Rattle file a live template may be written. */
enum class RattlePlace {
    /** Among the items of a file, a module, an impl or a trait. */
    ITEM,

    /** Among the statements of a body. */
    STATEMENT,

    /** Elsewhere in the code. */
    OTHER,

    /** In a comment, a quoted text, a clause's text or a macro's tokens. */
    NONE;

    companion object {
        fun at(file: PsiFile, offset: Int): RattlePlace {
            if (file !is RtFile) return NONE
            val length = file.textLength
            if (length == 0) return ITEM
            val leaf = file.node.findLeafElementAt(offset.coerceIn(0, length - 1)) ?: return ITEM
            if (isText(leaf, offset)) return NONE
            val before = if (offset > 0) file.node.findLeafElementAt(offset - 1) else null
            // A line comment goes on to its line's end.
            if (before != null && before.elementType in LINE_COMMENTS && before.textRange.endOffset == offset) return NONE
            var node: ASTNode? = leaf
            while (node != null) {
                if (node.elementType === RtElementTypes.TOKEN_TREE) return NONE
                node = node.treeParent
            }
            // What the place is a child of: the first node around that began before it.
            var parent: ASTNode = if (offset >= length) file.node else leaf
            while (parent.treeParent != null && (parent.startOffset >= offset || parent.firstChildNode == null)) {
                parent = parent.treeParent
            }
            return when {
                parent.treeParent == null || parent.elementType === RtElementTypes.MEMBERS -> ITEM
                parent.elementType === RtElementTypes.BLOCK -> STATEMENT
                else -> OTHER
            }
        }

        private fun isText(leaf: ASTNode, offset: Int): Boolean {
            val type = leaf.elementType
            val inside = offset > leaf.startOffset
            return inside && (type in RtTokens.COMMENTS || type in RtTokens.QUOTED || type === RtTokens.ANTT_CODE)
        }

        private val LINE_COMMENTS = com.intellij.psi.tree.TokenSet.create(
            RtTokens.LINE_COMMENT, RtTokens.OUTER_LINE_DOC, RtTokens.INNER_LINE_DOC,
        )
    }
}

/** Anywhere in Rattle's code. */
open class RattleTemplateContext(name: String = "Rattle") : TemplateContextType(name) {
    override fun isInContext(context: TemplateActionContext): Boolean {
        val place = RattlePlace.at(context.file, context.startOffset)
        return place != RattlePlace.NONE && accepts(place)
    }

    protected open fun accepts(place: RattlePlace): Boolean = true
}

class RattleItemTemplateContext : RattleTemplateContext(RattleBundle.message("template.contexts.item")) {
    override fun accepts(place: RattlePlace): Boolean = place == RattlePlace.ITEM
}

class RattleStatementTemplateContext : RattleTemplateContext(RattleBundle.message("template.contexts.statement")) {
    override fun accepts(place: RattlePlace): Boolean = place == RattlePlace.STATEMENT
}

/** Anywhere in an AnTT file but its comments and quoted texts. */
class AnttTemplateContext : TemplateContextType("AnTT") {
    override fun isInContext(context: TemplateActionContext): Boolean {
        val file = context.file as? AnttFile ?: return false
        val offset = context.startOffset
        val length = file.textLength
        if (length == 0) return true
        val leaf = file.node.findLeafElementAt(offset.coerceIn(0, length - 1)) ?: return true
        if (offset > leaf.startOffset && (leaf.elementType in AnttTokens.COMMENTS || leaf.elementType === AnttTokens.TEXT)) {
            return false
        }
        val before = if (offset > 0) file.node.findLeafElementAt(offset - 1) else null
        if (before != null && before.elementType === AnttTokens.LINE_COMMENT && before.textRange.endOffset == offset) return false
        return leaf.elementType !== TokenType.BAD_CHARACTER
    }
}
