package ai.dev.tools.rattle.duplicates

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import com.intellij.lang.LighterAST
import com.intellij.lang.LighterASTNode
import com.intellij.lang.LighterASTTokenNode
import com.intellij.psi.TokenType
import com.intellij.psi.tree.TokenSet
import com.jetbrains.clones.core.LighterAstNodeHashCache
import com.jetbrains.clones.core.NodeHash
import com.jetbrains.clones.languagescope.common.CommonDuplicateScope

/**
 * What the inspection "Duplicated code fragment" compares in Rattle's code. Comments, spaces and commas
 * don't count; a literal, a variable's name, and the name of a field or of what is called can each be
 * taken as equal to any other, by Settings | Editor | Duplicates. A fragment is weighed by its tokens, and
 * a list in brackets alone is no duplicate.
 */
class RattleDuplicateScope : CommonDuplicateScope() {
    override val languageName: String get() = "Rattle"

    override fun getIndexVersion(): Int = 2

    override fun isNoise(ast: LighterAST, node: LighterASTNode): Boolean = node.tokenType in NOISE

    override fun isIgnoredAsDuplicate(ast: LighterAST, node: LighterASTNode): Boolean = node.tokenType in IGNORED

    override fun weightOf(ast: LighterAST, node: LighterASTNode): Int = when {
        node.tokenType === RtElementTypes.BLOCK -> 3
        node is LighterASTTokenNode -> 1
        else -> 0
    }

    /**
     * `a + b` is the code that `b + a` is: the operands of an operator that most types let turn around are
     * weighed in one order, as the scope of Java does. It is a likeness of code and no claim that the two
     * are equal: an `Add` of some type may not be so.
     */
    override fun hashOf(cache: LighterAstNodeHashCache, ast: LighterAST, node: LighterASTNode, children: List<NodeHash>): Long {
        if (node.tokenType === RtElementTypes.BINARY_EXPR && children.size == 3 && children[1].node.tokenType in TURNING) {
            val (first, second) = if (children[0].hash <= children[2].hash) children[0] to children[2] else children[2] to children[0]
            return super.hashOf(cache, ast, node, listOf(first, children[1], second))
        }
        return super.hashOf(cache, ast, node, children)
    }

    override fun isAnonymized(ast: LighterAST, node: LighterASTTokenNode): Boolean {
        val type = node.tokenType
        if (type in RtTokens.LITERALS) return indexConfiguration.anonymizeLiterals
        if (type !== RtTokens.IDENTIFIER) return false
        val parent = ast.getParent(node) ?: return false
        return when (parent.tokenType) {
            RtElementTypes.METHOD_CALL_EXPR, RtElementTypes.FIELD_EXPR -> indexConfiguration.anonymizeFunctions
            RtElementTypes.BINDING_PAT -> indexConfiguration.anonymizeIdentifiers
            RtElementTypes.PATH -> {
                // A path of one name that is an expression: a variable, or the function of a call.
                val owner = ast.getParent(parent) ?: return false
                if (owner.tokenType !== RtElementTypes.PATH_EXPR) return false
                if (ast.getParent(owner)?.tokenType === RtElementTypes.CALL_EXPR) {
                    indexConfiguration.anonymizeFunctions
                } else {
                    indexConfiguration.anonymizeIdentifiers
                }
            }
            else -> false
        }
    }

    private companion object {
        val NOISE: TokenSet = TokenSet.orSet(RtTokens.COMMENTS, TokenSet.create(TokenType.WHITE_SPACE, RtTokens.COMMA))

        /** The operators whose operands may change places. */
        val TURNING: TokenSet = TokenSet.create(
            RtTokens.PLUS, RtTokens.STAR, RtTokens.AND, RtTokens.OR, RtTokens.CARET, RtTokens.EQ_EQ, RtTokens.NE,
            RtTokens.AND_AND, RtTokens.OR_OR,
        )

        val IGNORED: TokenSet = TokenSet.create(
            RtElementTypes.BLOCK, RtElementTypes.BLOCK_EXPR, RtElementTypes.MATCH_ARM, RtElementTypes.MEMBERS,
            RtElementTypes.WHERE_CLAUSE, RtElementTypes.VALUE_ARGUMENT_LIST, RtElementTypes.VALUE_PARAMETER_LIST,
            RtElementTypes.TYPE_ARGUMENT_LIST, RtElementTypes.TYPE_PARAMETER_LIST,
        )
    }
}
