package ai.dev.tools.rattle.ide.formatter

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import com.intellij.formatting.Alignment
import com.intellij.formatting.Block
import com.intellij.formatting.ChildAttributes
import com.intellij.formatting.FormattingContext
import com.intellij.formatting.FormattingModel
import com.intellij.formatting.FormattingModelBuilder
import com.intellij.formatting.FormattingModelEx
import com.intellij.formatting.FormattingModelWithShiftIndentInsideDocumentRange
import com.intellij.formatting.FormattingModelProvider
import com.intellij.formatting.Indent
import com.intellij.formatting.Spacing
import com.intellij.formatting.Wrap
import com.intellij.lang.ASTNode
import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.TextRange
import com.intellij.psi.TokenType
import com.intellij.psi.formatter.common.AbstractBlock
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

/**
 * Indents Rattle as its own formatter does (`rattle/tools/format`): four spaces inside braces, brackets
 * and parentheses, four where a statement or an expression goes on, and four for a function's clauses.
 * Within a line it puts the spaces that formatter puts ([RattleSpacingTable]). Line breaks stay as they
 * are written.
 */
class RattleFormattingModelBuilder : FormattingModelBuilder {
    override fun createModel(formattingContext: FormattingContext): FormattingModel {
        val file = formattingContext.containingFile
        val root = RattleBlock(file.node, Indent.getAbsoluteNoneIndent())
        val model = FormattingModelProvider.createFormattingModelForPsiFile(file, root, formattingContext.codeStyleSettings)
        return RattleFormattingModel(model as FormattingModelEx)
    }
}

/**
 * A token of several lines moves with its first line: a comment keeps its shape so. A quoted text does
 * not, since its lines are the text itself; and neither do a macro's tokens if they hold such a text.
 */
class RattleFormattingModel(private val model: FormattingModelEx) :
    FormattingModelEx by model, FormattingModelWithShiftIndentInsideDocumentRange {
    override fun shiftIndentInsideDocumentRange(document: Document, node: ASTNode?, range: TextRange, indent: Int): TextRange? =
        if (node != null && RattleIndents.keepsItsLines(node)) range else null

    override fun adjustWhiteSpaceInsideDocument(node: ASTNode?, whiteSpace: String): String = whiteSpace
}

class RattleBlock(node: ASTNode, private val indent: Indent) : AbstractBlock(node, null as Wrap?, null as Alignment?) {
    override fun buildChildren(): List<Block> {
        val blocks = ArrayList<Block>()
        if (isLeaf) return blocks
        var child = myNode.firstChildNode
        while (child != null) {
            if (child.elementType !== TokenType.WHITE_SPACE && child.textLength > 0) {
                if (RattleIndents.leadsLine(myNode, child)) {
                    // `&& b` and `.c()` on a line of their own: what they hold is indented from that line.
                    val rest = generateSequence(child) { it.treeNext }.filter { it.elementType !== TokenType.WHITE_SPACE && it.textLength > 0 }.toList()
                    blocks += RattleGroupBlock(rest, RattleIndents.ofLeader(myNode, child))
                    break
                }
                blocks += RattleBlock(child, RattleIndents.of(myNode, child))
            }
            child = child.treeNext
        }
        return blocks
    }

    override fun getIndent(): Indent = indent

    override fun getSpacing(child1: Block?, child2: Block): Spacing? = RattleSpaces.between(child1, child2)

    /** A macro's rules and the arguments that are no expressions are tokens that stay where they are written. */
    override fun isLeaf(): Boolean = myNode.firstChildNode == null || myNode.elementType === RtElementTypes.TOKEN_TREE

    override fun getChildAttributes(newChildIndex: Int): ChildAttributes =
        ChildAttributes(RattleIndents.ofNewChild(myNode, newChildIndex, subBlocks), null)

    override fun isIncomplete(): Boolean = RattleIndents.isOpen(myNode)
}

/** The rest of an expression from the operator or the dot that begins a line: `&& b`, `.c(d)`. */
class RattleGroupBlock(private val nodes: List<ASTNode>, private val indent: Indent) : Block {
    private val children: List<Block> by lazy { nodes.map { RattleBlock(it, Indent.getNoneIndent()) } }

    override fun getTextRange(): TextRange = TextRange(nodes.first().startOffset, nodes.last().textRange.endOffset)

    override fun getSubBlocks(): List<Block> = children

    override fun getWrap(): Wrap? = null

    override fun getIndent(): Indent = indent

    override fun getAlignment(): Alignment? = null

    override fun getSpacing(child1: Block?, child2: Block): Spacing? = RattleSpaces.between(child1, child2)

    override fun getChildAttributes(newChildIndex: Int): ChildAttributes = ChildAttributes(Indent.getNoneIndent(), null)

    override fun isIncomplete(): Boolean = false

    override fun isLeaf(): Boolean = false
}

/** The spaces between two blocks of a line. The line breaks, and the blank lines, stay as they are written. */
object RattleSpaces {
    private const val BLANK_LINES = 1000

    private val none: Spacing = Spacing.createSpacing(0, 0, 0, true, BLANK_LINES)
    private val one: Spacing = Spacing.createSpacing(1, 1, 0, true, BLANK_LINES)

    private fun first(block: Block): ASTNode? = when (block) {
        is RattleBlock -> RattleSpacingTable.firstToken(block.node)
        is RattleGroupBlock -> block.subBlocks.firstOrNull()?.let(::first)
        else -> null
    }

    private fun last(block: Block): ASTNode? = when (block) {
        is RattleBlock -> RattleSpacingTable.lastToken(block.node)
        is RattleGroupBlock -> block.subBlocks.lastOrNull()?.let(::last)
        else -> null
    }

    fun between(before: Block?, after: Block): Spacing? {
        val left = before?.let(::last) ?: return null
        val right = first(after) ?: return null
        return when (RattleSpacingTable.of(left, right)) {
            0 -> none
            1 -> one
            else -> null
        }
    }
}

object RattleIndents {
    private val OPENERS = TokenSet.create(RtTokens.LBRACE, RtTokens.LPAREN, RtTokens.LBRACKET)
    private val CLOSERS = TokenSet.create(RtTokens.RBRACE, RtTokens.RPAREN, RtTokens.RBRACKET)

    /** Lists in `<` and `>`. Elsewhere those are operators. */
    private val ANGLED = TokenSet.create(RtElementTypes.TYPE_PARAMETER_LIST, RtElementTypes.TYPE_ARGUMENT_LIST)

    /** What stands under its header at the header's own indent: a body, an `else`, a `where`. */
    private val BODIES = TokenSet.create(
        RtElementTypes.BLOCK, RtElementTypes.MEMBERS, RtElementTypes.ENUM_BODY, RtElementTypes.NAMED_FIELDS,
        RtElementTypes.MATCH_BODY, RtElementTypes.ELSE_BRANCH, RtElementTypes.BLOCK_EXPR, RtElementTypes.LET_ELSE,
        RtTokens.ELSE, RtTokens.WHERE,
    )

    /** An expression whose later part may begin a line with its operator. */
    private val OPERATIONS = TokenSet.create(RtElementTypes.BINARY_EXPR, RtElementTypes.RANGE_EXPR, RtElementTypes.CAST_EXPR)

    /** An expression whose later part may begin a line with its dot. */
    private val POSTFIX = TokenSet.create(RtElementTypes.METHOD_CALL_EXPR, RtElementTypes.FIELD_EXPR, RtElementTypes.AWAIT_EXPR)

    private fun startsLine(node: ASTNode): Boolean {
        val before = node.treePrev ?: return false
        return before.elementType === TokenType.WHITE_SPACE && before.textContains('\n')
    }

    /** Whether a child is the operator or the dot that a later line of its expression begins with. */
    fun leadsLine(parent: ASTNode, child: ASTNode): Boolean {
        if (child.firstChildNode != null || !startsLine(child) || child.elementType in RtTokens.COMMENTS) return false
        return when (parent.elementType) {
            in OPERATIONS -> true
            in POSTFIX -> child.elementType === RtTokens.DOT
            else -> false
        }
    }

    /** Where a later line of the same node is a line that goes on. */
    private val CONTINUED = TokenSet.create(
        RtElementTypes.LET_STMT, RtElementTypes.BINARY_EXPR, RtElementTypes.METHOD_CALL_EXPR, RtElementTypes.FIELD_EXPR,
        RtElementTypes.CAST_EXPR, RtElementTypes.RANGE_EXPR, RtElementTypes.RETURN_EXPR, RtElementTypes.BREAK_EXPR,
        RtElementTypes.CONSTANT, RtElementTypes.STATIC_ITEM, RtElementTypes.TYPE_ALIAS, RtElementTypes.LAMBDA_EXPR,
        RtElementTypes.MATCH_ARM, RtElementTypes.STRUCT_LITERAL_FIELD, RtElementTypes.NAMED_FIELD,
        RtElementTypes.VALUE_PARAMETER, RtElementTypes.WHERE_PREDICATE, RtElementTypes.BOUNDS, RtElementTypes.TRY_EXPR,
        RtElementTypes.AWAIT_EXPR, RtElementTypes.INDEX_EXPR, RtElementTypes.CALL_EXPR, RtElementTypes.UNARY_EXPR,
        RtElementTypes.REF_EXPR, RtElementTypes.USE_ITEM, RtElementTypes.FUNCTION, RtElementTypes.IF_EXPR,
        RtElementTypes.WHILE_EXPR, RtElementTypes.FOR_EXPR, RtElementTypes.MATCH_EXPR, RtElementTypes.LET_EXPR,
        RtElementTypes.LET_ELSE, RtElementTypes.IMPL_ITEM, RtElementTypes.TRAIT_ITEM, RtElementTypes.STRUCT_ITEM,
        RtElementTypes.ENUM_ITEM, RtElementTypes.ENUM_VARIANT, RtElementTypes.MACRO_EXPR, RtElementTypes.MACRO_CALL,
        RtElementTypes.FIELD_PAT, RtElementTypes.MATCH_GUARD, RtElementTypes.RET_TYPE, RtElementTypes.GHOST_FIELD,
        RtElementTypes.WHERE_CLAUSE,
    )

    /** What comes before its item on lines of its own. */
    private val LEADING = TokenSet.orSet(
        RtTokens.COMMENTS,
        TokenSet.create(RtElementTypes.OUTER_ATTR, RtElementTypes.INNER_ATTR, RtElementTypes.VISIBILITY, RtElementTypes.LABEL_DECL),
    )

    private fun opener(parent: ASTNode): ASTNode? {
        val angled = parent.elementType in ANGLED
        var child = parent.firstChildNode
        while (child != null) {
            val type = child.elementType
            if (type in OPENERS || (angled && type === RtTokens.LT)) return child
            child = child.treeNext
        }
        return null
    }

    private fun closer(parent: ASTNode): ASTNode? {
        val angled = parent.elementType in ANGLED
        var child = parent.lastChildNode
        while (child != null) {
            val type = child.elementType
            if (type in CLOSERS || (angled && type === RtTokens.GT)) return child
            child = child.treePrev
        }
        return null
    }

    /** Whether the later lines of a node are text that must stay as it is written. */
    fun keepsItsLines(node: ASTNode): Boolean {
        if (node.elementType in RtTokens.STRING_LITERALS || node.elementType === RtTokens.ANTT_CODE) return true
        if (node.firstChildNode == null) return false
        var leaf: ASTNode? = com.intellij.psi.impl.source.tree.TreeUtil.findFirstLeaf(node)
        val end = node.textRange.endOffset
        while (leaf != null && leaf.startOffset < end) {
            if (leaf.elementType in RtTokens.STRING_LITERALS && leaf.textContains('\n')) return true
            leaf = com.intellij.psi.impl.source.tree.TreeUtil.nextLeaf(leaf)
        }
        return false
    }

    /** Whether a node's bracket still waits for its pair. */
    fun isOpen(node: ASTNode): Boolean = opener(node) != null && closer(node) == null

    private fun isFirst(parent: ASTNode, child: ASTNode): Boolean {
        var before = child.treePrev
        while (before != null) {
            val type = before.elementType
            if (type !== TokenType.WHITE_SPACE && type !in LEADING && before.textLength > 0) return false
            before = before.treePrev
        }
        return true
    }

    private fun previousLeaf(node: ASTNode): ASTNode? {
        var leaf = com.intellij.psi.impl.source.tree.TreeUtil.prevLeaf(node)
        while (leaf != null && (leaf.elementType === TokenType.WHITE_SPACE || leaf.textLength == 0)) {
            leaf = com.intellij.psi.impl.source.tree.TreeUtil.prevLeaf(leaf)
        }
        return leaf
    }

    private val CHAIN = TokenSet.create(
        RtElementTypes.METHOD_CALL_EXPR, RtElementTypes.FIELD_EXPR, RtElementTypes.AWAIT_EXPR, RtElementTypes.TRY_EXPR,
    )

    private fun firstChild(node: ASTNode): ASTNode? {
        var child = node.firstChildNode
        while (child != null && (child.elementType === TokenType.WHITE_SPACE || child.textLength == 0)) child = child.treeNext
        return child
    }

    private fun lastLeaf(node: ASTNode): ASTNode {
        var leaf = node
        while (true) {
            var child = leaf.lastChildNode ?: return leaf
            while (child.elementType === TokenType.WHITE_SPACE || child.textLength == 0) child = child.treePrev ?: return leaf
            leaf = child
        }
    }

    /** Whether a closing bracket begins its line, alone or as the first of several: `)`, `})` or `)?`. */
    private fun closesLine(closer: ASTNode?): Boolean {
        var leaf = closer
        while (leaf != null && leaf.elementType === RtTokens.QUESTION) leaf = previousLeaf(leaf)
        while (leaf != null && leaf.elementType in CLOSERS) {
            if (startsLine(leaf)) return true
            leaf = previousLeaf(leaf)
        }
        return false
    }

    private fun closesOnOwnLine(node: ASTNode): Boolean = closesLine(lastLeaf(node))

    /**
     * How far the operator or the dot that begins a line stands from its expression's first line. A chain
     * goes on under a bracket that closes on a line of its own, if that ends what the chain begins with, or
     * if no earlier link of the chain began a line:
     *
     *     f(             a.b(           a
     *         x,             x,             .b(
     *     )              )                      x,
     *     .c()           .c()               )
     *                                       .c()
     */
    fun ofLeader(parent: ASTNode, leader: ASTNode): Indent {
        if (leader.elementType !== RtTokens.DOT) return Indent.getNormalIndent()
        var receiver = firstChild(parent)
        var isBroken = false
        while (receiver != null && receiver.elementType in CHAIN) {
            val dot = receiver.findChildByType(RtTokens.DOT)
            if (dot != null && startsLine(dot)) isBroken = true
            receiver = firstChild(receiver)
        }
        if (receiver != null && closesOnOwnLine(receiver)) return Indent.getNoneIndent()
        return if (closesLine(previousLeaf(leader)) && !isBroken) Indent.getNoneIndent() else Indent.getNormalIndent()
    }

    /** How far a child stands from the line that its parent begins on. */
    fun of(parent: ASTNode, child: ASTNode): Indent {
        val type = child.elementType
        val parentType = parent.elementType
        if (parent.treeParent == null) return Indent.getAbsoluteNoneIndent()
        val open = opener(parent)
        if (open != null && child.startOffset > open.startOffset) {
            val close = closer(parent)
            if (close == null || child.startOffset < close.startOffset) return Indent.getNormalIndent()
            if (child === close) return Indent.getNoneIndent()
        }
        if (child === open) return Indent.getNoneIndent()
        if (type === RtElementTypes.CLAUSE) return Indent.getNormalIndent()
        // `where` stands under its item, and its bounds under it. A `logic l` stands with the clauses.
        if (type === RtElementTypes.WHERE_CLAUSE) {
            return if (child.firstChildNode?.elementType === RtTokens.WHERE) Indent.getNoneIndent() else Indent.getNormalIndent()
        }
        // An arm's block on a line of its own, after a pattern or a guard that took several, is its value.
        // It goes back under the arm if its guard took several lines itself.
        if (type in BODIES) {
            if (parentType !== RtElementTypes.MATCH_ARM) return Indent.getNoneIndent()
            val guard = parent.findChildByType(RtElementTypes.MATCH_GUARD)
            return if (guard != null && guard.textContains('\n')) Indent.getNoneIndent() else Indent.getNormalIndent()
        }
        if (isFirst(parent, child)) return Indent.getNoneIndent()
        if (type in LEADING && type !in RtTokens.COMMENTS) return Indent.getNoneIndent()
        return continuation(parentType, type)
    }

    private fun continuation(parent: IElementType, child: IElementType): Indent = when {
        parent in CONTINUED -> Indent.getNormalIndent()
        else -> Indent.getNoneIndent()
    }

    /** Where a new line stands when Enter is pressed after the child before [index]. */
    fun ofNewChild(parent: ASTNode, index: Int, blocks: List<Block>): Indent {
        if (parent.treeParent == null) return Indent.getNoneIndent()
        val open = opener(parent) ?: return if (parent.elementType in CONTINUED && index > 0) Indent.getNormalIndent() else Indent.getNoneIndent()
        val before = blocks.getOrNull(index - 1) as? AbstractBlock ?: return Indent.getNoneIndent()
        val close = closer(parent)
        val inside = before.node.startOffset >= open.startOffset && (close == null || before.node !== close)
        return if (inside) Indent.getNormalIndent() else Indent.getNoneIndent()
    }
}
