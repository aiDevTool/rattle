package ai.dev.tools.rattle.ide.formatter

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtAttribute
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtItem
import com.intellij.lang.ASTNode
import com.intellij.psi.TokenType
import com.intellij.psi.impl.source.tree.TreeUtil

/**
 * How many spaces stand between two tokens of a line: none or one. Rattle's own formatter
 * (`rattle/tools/format`) decides that from its tree, and the table here is what it did in every file of
 * Rattle's repository, by the two tokens and by what holds them. `RattleSpacingCorpusTest` writes the table.
 */
object RattleSpacingTable {
    const val RESOURCE = "/rattle/spacing.tsv"

    private val table: Map<String, Int> by lazy {
        val found = HashMap<String, Int>()
        RattleSpacingTable::class.java.getResourceAsStream(RESOURCE)?.bufferedReader(Charsets.UTF_8)?.useLines { lines ->
            for (line in lines) {
                val tab = line.indexOf('\t')
                if (tab > 0) found[line.substring(tab + 1)] = line.substring(0, tab).toInt()
            }
        }
        found
    }

    /** The table's keys for two tokens, from the one that says most to the one that says least. */
    fun keys(left: ASTNode, right: ASTNode): List<String> {
        val pair = "${left.elementType} ${right.elementType}"
        val common = TreeUtil.findCommonParent(left, right)?.elementType
        return listOf("$pair | ${left.treeParent?.elementType} ${right.treeParent?.elementType} | $common", "$pair | $common", pair)
    }

    /**
     * Whether the formatter leaves the token as it is written: in a macro's tokens and in a clause, which
     * it doesn't lay out, and in an item with a derive or `#[rattlefmt::skip]`, which it copies.
     */
    fun isKept(leaf: ASTNode): Boolean {
        if (RtTokens.COMMENTS.contains(leaf.elementType)) return true
        var node: ASTNode? = leaf
        while (node != null) {
            val type = node.elementType
            if (type === RtElementTypes.TOKEN_TREE || type === RtElementTypes.ANTT_BLOCK) return true
            val element = node.psi
            if (element is RtItem && element.attributes.any { it.attributeName == "derive" || it.attributeName == "rattlefmt::skip" }) return true
            if (element is RtAttribute) return false
            node = node.treeParent
        }
        return false
    }

    /** The spaces between two tokens that follow one another, or null if nothing is known of such a pair. */
    fun of(left: ASTNode, right: ASTNode): Int? {
        if (isKept(left) || isKept(right)) return null
        for (key in keys(left, right)) table[key]?.let { return it }
        return null
    }

    /** The first token of a node that has a text, and the last one. */
    fun firstToken(node: ASTNode): ASTNode? {
        var leaf: ASTNode? = TreeUtil.findFirstLeaf(node)
        while (leaf != null && (leaf.elementType === TokenType.WHITE_SPACE || leaf.textLength == 0)) {
            leaf = TreeUtil.nextLeaf(leaf)
            if (leaf != null && !node.textRange.contains(leaf.textRange)) return null
        }
        return leaf
    }

    fun lastToken(node: ASTNode): ASTNode? {
        var leaf: ASTNode? = TreeUtil.findLastLeaf(node)
        while (leaf != null && (leaf.elementType === TokenType.WHITE_SPACE || leaf.textLength == 0)) {
            leaf = TreeUtil.prevLeaf(leaf)
            if (leaf != null && !node.textRange.contains(leaf.textRange)) return null
        }
        return leaf
    }
}
