package ai.dev.tools.rattle.ide.intentions

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtAttribute
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtMeta
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.resolve.RtInference
import ai.dev.tools.rattle.resolve.RtPathResolver
import ai.dev.tools.rattle.resolve.RtResolveContext
import com.intellij.codeInsight.intention.impl.BaseIntentionAction
import com.intellij.lang.ASTNode
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.PsiTreeUtil

/**
 * What an intention does to the text: [text] takes the place of [range]. The caret goes [caret] characters
 * into the new text and selects [selected] of them; with no [caret] it stays where the text leaves it.
 * The lines of the new text are indented again if [reindent] is set.
 */
class Change(
    val title: String,
    val range: TextRange,
    val text: String,
    val caret: Int? = null,
    val selected: Int = 0,
    val reindent: Boolean = false,
)

/** An intention of Rattle: it is there where [change] finds what to do at the caret. */
abstract class RattleIntention(private val family: String) : BaseIntentionAction() {
    /** What to do, for the token at the caret. */
    abstract fun change(file: RtFile, leaf: PsiElement): Change?

    override fun getFamilyName(): String = family

    private fun find(editor: Editor, file: PsiFile): Change? {
        if (file !is RtFile) return null
        val offset = editor.caretModel.offset
        // Just after a word the caret is still at it.
        for (at in intArrayOf(offset, offset - 1)) {
            val leaf = if (at >= 0) file.findElementAt(at) else null
            if (leaf == null || leaf.node.elementType === RtTokens.WHITE_SPACE || leaf.node.elementType in RtTokens.COMMENTS) continue
            change(file, leaf)?.let { return it }
        }
        return null
    }

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean {
        val change = find(editor ?: return false, file ?: return false) ?: return false
        text = change.title
        return true
    }

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        if (editor == null || file == null) return
        val change = find(editor, file) ?: return
        val document = editor.document
        val start = change.range.startOffset
        document.replaceString(start, change.range.endOffset, change.text)
        val documents = PsiDocumentManager.getInstance(project)
        documents.commitDocument(document)
        if (change.caret != null) {
            // The caret is set first, so that it follows the lines as they move.
            editor.caretModel.moveToOffset(start + change.caret)
        }
        val marker = document.createRangeMarker(start + (change.caret ?: 0), start + (change.caret ?: 0) + change.selected)
        if (change.reindent) {
            CodeStyleManager.getInstance(project).adjustLineIndent(file, TextRange(start, start + change.text.length))
            documents.commitDocument(document)
        }
        if (change.caret != null) {
            editor.caretModel.moveToOffset(marker.startOffset)
            if (change.selected > 0) editor.selectionModel.setSelection(marker.startOffset, marker.endOffset)
        }
        marker.dispose()
    }
}

/** What the intentions ask of the tree. */
internal object Tree {
    /** The children that are code: no blanks and no comments. */
    fun kids(node: ASTNode): List<ASTNode> =
        node.getChildren(null).filter { it.elementType !== RtTokens.WHITE_SPACE && it.elementType !in RtTokens.COMMENTS }

    fun hasComment(node: ASTNode): Boolean = node.getChildren(null).any { it.elementType in RtTokens.COMMENTS }

    fun isExpression(node: ASTNode): Boolean = node.elementType in RtElementTypes.EXPRESSIONS

    /** The blanks that the line of an offset starts with. */
    fun indentAt(file: PsiFile, offset: Int): String {
        val text = file.viewProvider.contents
        var start = offset
        while (start > 0 && text[start - 1] != '\n') start--
        var end = start
        while (end < text.length && (text[end] == ' ' || text[end] == '\t')) end++
        return text.subSequence(start, end).toString()
    }

    const val STEP = "    "

    fun holdsLet(node: ASTNode): Boolean =
        node.elementType === RtElementTypes.LET_EXPR || PsiTreeUtil.findChildrenOfType(node.psi, PsiElement::class.java)
            .any { it.node.elementType === RtElementTypes.LET_EXPR }

    /** The operator of a binary expression, if it has its two sides. */
    fun operator(binary: ASTNode): ASTNode? {
        if (binary.elementType !== RtElementTypes.BINARY_EXPR) return null
        val kids = kids(binary)
        return if (kids.size == 3 && isExpression(kids[0]) && isExpression(kids[2])) kids[1] else null
    }

    /** How tightly an operator binds; 0 for one that is none of an expression's own, as `=`. */
    fun precedence(operator: IElementType?): Int = when (operator) {
        RtTokens.STAR, RtTokens.SLASH, RtTokens.PERCENT -> 10
        RtTokens.PLUS, RtTokens.MINUS -> 9
        RtTokens.SHL, RtTokens.SHR -> 8
        RtTokens.AND -> 7
        RtTokens.CARET -> 6
        RtTokens.OR -> 5
        RtTokens.EQ_EQ, RtTokens.NE, RtTokens.LT, RtTokens.GT, RtTokens.LE, RtTokens.GE -> 4
        RtTokens.AND_AND -> 3
        RtTokens.OR_OR -> 2
        else -> 0
    }

    private val ATOMS = setOf(
        RtElementTypes.PATH_EXPR, RtElementTypes.CALL_EXPR, RtElementTypes.METHOD_CALL_EXPR, RtElementTypes.FIELD_EXPR,
        RtElementTypes.INDEX_EXPR, RtElementTypes.PAREN_EXPR, RtElementTypes.LITERAL_EXPR, RtElementTypes.MACRO_EXPR,
        RtElementTypes.TRY_EXPR, RtElementTypes.UNARY_EXPR, RtElementTypes.TUPLE_EXPR, RtElementTypes.ARRAY_EXPR,
    )

    /**
     * The opposite of a condition. [operand] says that it goes beside a `&&` or a `||`, where what was
     * under a `!( )` keeps its brackets.
     */
    fun negate(node: ASTNode, operand: Boolean = false): String {
        val kids = kids(node)
        when (node.elementType) {
            RtElementTypes.UNARY_EXPR -> if (kids.size == 2 && kids[0].elementType === RtTokens.BANG) {
                val inner = kids[1]
                if (inner.elementType !== RtElementTypes.PAREN_EXPR) return inner.text
                val held = kids(inner).getOrNull(1) ?: return inner.text
                val loose = precedence(operator(held)?.elementType).let { it in 1..3 }
                return if (operand && loose) inner.text else held.text
            }
            RtElementTypes.LITERAL_EXPR -> when (node.text) {
                "true" -> return "false"
                "false" -> return "true"
            }
            RtElementTypes.BINARY_EXPR -> {
                val operator = operator(node)
                val other = when (operator?.elementType) {
                    RtTokens.EQ_EQ -> "!="
                    RtTokens.NE -> "=="
                    else -> null
                }
                // `<` has no opposite among the operators for a number that may be a NaN.
                if (other != null) return kids[0].text + " " + other + " " + kids[2].text
            }
        }
        return if (node.elementType in ATOMS) "!" + node.text else "!(" + node.text + ")"
    }
}

/** `a + b` to `b + a`, and `a < b` to `b > a`. */
class FlipBinaryIntention : RattleIntention(RattleBundle.message("intentions.flip.a.binary.expression")) {
    private val flipped = mapOf(
        RtTokens.PLUS to "+", RtTokens.STAR to "*", RtTokens.AND to "&", RtTokens.OR to "|", RtTokens.CARET to "^",
        RtTokens.EQ_EQ to "==", RtTokens.NE to "!=", RtTokens.AND_AND to "&&", RtTokens.OR_OR to "||",
        RtTokens.LT to ">", RtTokens.GT to "<", RtTokens.LE to ">=", RtTokens.GE to "<=",
    )

    private val refused = setOf(
        RtElementTypes.LAMBDA_EXPR, RtElementTypes.RANGE_EXPR, RtElementTypes.RETURN_EXPR, RtElementTypes.BREAK_EXPR,
    )

    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val binary = leaf.node.treeParent ?: return null
        val operator = Tree.operator(binary) ?: return null
        if (operator !== leaf.node) return null
        val other = flipped[operator.elementType] ?: return null
        val (left, _, right) = Tree.kids(binary)
        if (Tree.holdsLet(left) || Tree.holdsLet(right) || right.elementType in refused) return null
        val mine = Tree.precedence(operator.elementType)
        // On the right, an expression that binds no tighter would be read apart: `c + (a - b)`.
        val leftBinds = Tree.precedence(Tree.operator(left)?.elementType)
        val moved = if (leftBinds in 1..mine) "(" + left.text + ")" else left.text
        // `x as usize < y` would start a list of type arguments.
        val first = if (right.elementType === RtElementTypes.CAST_EXPR && other == "<") "(" + right.text + ")" else right.text
        val title = if (other == operator.text) RattleBundle.message("intentions.flip", operator.text) else RattleBundle.message("intentions.flip.to", operator.text, other)
        return Change(title, binary.textRange, "$first $other $moved")
    }
}

/** `if c { a } else { b }` to `if !c { b } else { a }`. */
class InvertIfIntention : RattleIntention(RattleBundle.message("intentions.invert.an.if")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        if (leaf.node.elementType !== RtTokens.IF) return null
        val expression = leaf.node.treeParent?.takeIf { it.elementType === RtElementTypes.IF_EXPR } ?: return null
        val kids = Tree.kids(expression)
        if (kids.size != 4 || kids[0] !== leaf.node || kids[2].elementType !== RtElementTypes.BLOCK) return null
        if (kids[3].elementType !== RtElementTypes.ELSE_BRANCH || Tree.holdsLet(kids[1])) return null
        val other = Tree.kids(kids[3]).getOrNull(1)?.takeIf { it.elementType === RtElementTypes.BLOCK_EXPR } ?: return null
        if (Tree.kids(other).size != 1) return null
        val text = "if " + Tree.negate(kids[1]) + " " + other.text + " else " + kids[2].text
        return Change(RattleBundle.message("intentions.invert.if"), expression.textRange, text, caret = 0)
    }
}

/** `a && b` to `!(!a || !b)`, and `!(a && b)` to `!a || !b`. */
class DeMorganIntention : RattleIntention(RattleBundle.message("intentions.apply.de.morgans.law")) {
    private val tight = setOf(
        RtElementTypes.BINARY_EXPR, RtElementTypes.UNARY_EXPR, RtElementTypes.CAST_EXPR, RtElementTypes.METHOD_CALL_EXPR,
        RtElementTypes.FIELD_EXPR, RtElementTypes.TRY_EXPR, RtElementTypes.REF_EXPR, RtElementTypes.INDEX_EXPR,
    )

    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val type = leaf.node.elementType
        if (type !== RtTokens.AND_AND && type !== RtTokens.OR_OR) return null
        var top = leaf.node.treeParent ?: return null
        if (Tree.operator(top) !== leaf.node) return null
        while (true) {
            val above = top.treeParent ?: break
            if (Tree.operator(above)?.elementType !== type) break
            top = above
        }
        val operands = ArrayList<ASTNode>()
        fun collect(node: ASTNode) {
            if (Tree.operator(node)?.elementType === type) {
                val kids = Tree.kids(node)
                collect(kids[0])
                collect(kids[2])
            } else {
                operands += node
            }
        }
        collect(top)
        if (operands.any(Tree::holdsLet)) return null
        val other = if (type === RtTokens.AND_AND) "||" else "&&"
        val joined = operands.joinToString(" $other ") { Tree.negate(it, operand = true) }
        val title = RattleBundle.message("intentions.apply.de.morgans.law.to", leaf.text)
        val brackets = top.treeParent?.takeIf { it.elementType === RtElementTypes.PAREN_EXPR }
        val not = brackets?.treeParent?.takeIf {
            it.elementType === RtElementTypes.UNARY_EXPR && Tree.kids(it).firstOrNull()?.elementType === RtTokens.BANG
        }
        if (not != null) {
            val text = if (not.treeParent?.elementType in tight) "($joined)" else joined
            return Change(title, not.textRange, text)
        }
        return Change(title, top.textRange, "!($joined)")
    }
}

private fun arm(leaf: PsiElement): List<ASTNode>? {
    if (leaf.node.elementType !== RtTokens.FAT_ARROW) return null
    val arm = leaf.node.treeParent?.takeIf { it.elementType === RtElementTypes.MATCH_ARM } ?: return null
    val kids = Tree.kids(arm)
    val arrow = kids.indexOf(leaf.node)
    return if (arrow >= 1 && arrow + 1 < kids.size && Tree.isExpression(kids[arrow + 1])) kids.subList(arrow + 1, kids.size) else null
}

/** The one expression of a plain block `{ e }`, or the block's node if it is `{}`. */
private fun soleExpression(body: ASTNode): ASTNode? {
    if (body.elementType !== RtElementTypes.BLOCK_EXPR) return null
    val block = Tree.kids(body).singleOrNull()?.takeIf { it.elementType === RtElementTypes.BLOCK } ?: return null
    if (Tree.hasComment(block)) return null
    val kids = Tree.kids(block)
    if (kids.size != 3 || kids[1].elementType !== RtElementTypes.EXPR_STMT) return null
    return Tree.kids(kids[1]).singleOrNull()?.takeIf(Tree::isExpression)
}

/** `P => e,` to `P => { e }`. */
class AddArmBracesIntention : RattleIntention(RattleBundle.message("intentions.add.braces.to.a.match.arm")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val rest = arm(leaf) ?: return null
        val body = rest[0]
        if (body.elementType === RtElementTypes.BLOCK_EXPR) return null
        val indent = Tree.indentAt(file, leaf.textOffset)
        val text = "{\n" + indent + Tree.STEP + body.text + "\n" + indent + "}"
        return Change(RattleBundle.message("intentions.add.braces.to.the.arm"), TextRange(body.startOffset, rest.last().textRange.endOffset), text, reindent = true)
    }
}

/** `P => { e }` to `P => e,`. */
class RemoveArmBracesIntention : RattleIntention(RattleBundle.message("intentions.remove.braces.from.a.match.arm")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val rest = arm(leaf) ?: return null
        val inner = soleExpression(rest[0]) ?: return null
        return Change(RattleBundle.message("intentions.remove.braces.from.the.arm"), TextRange(rest[0].startOffset, rest.last().textRange.endOffset), inner.text + ",", reindent = true)
    }
}

/** `if let P = e { a } else { b }` to a `match`. */
class IfLetToMatchIntention : RattleIntention(RattleBundle.message("intentions.replace.if.let.with.match")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        if (leaf.node.elementType !== RtTokens.IF) return null
        val expression = leaf.node.treeParent?.takeIf { it.elementType === RtElementTypes.IF_EXPR } ?: return null
        if (expression.treeParent?.elementType === RtElementTypes.ELSE_BRANCH) return null
        val kids = Tree.kids(expression)
        if (kids.size !in 3..4 || kids[0] !== leaf.node) return null
        if (kids[1].elementType !== RtElementTypes.LET_EXPR || kids[2].elementType !== RtElementTypes.BLOCK) return null
        val let = Tree.kids(kids[1])
        if (let.size != 4 || let[2].elementType !== RtTokens.EQ) return null
        val otherwise = if (kids.size == 4) {
            if (kids[3].elementType !== RtElementTypes.ELSE_BRANCH) return null
            (Tree.kids(kids[3]).getOrNull(1) ?: return null).text
        } else {
            "{}"
        }
        val indent = Tree.indentAt(file, expression.startOffset)
        val text = "match " + let[3].text + " {\n" +
            indent + Tree.STEP + let[1].text + " => " + kids[2].text + "\n" +
            indent + Tree.STEP + "_ => " + otherwise + "\n" + indent + "}"
        return Change(RattleBundle.message("intentions.replace.if.let.with.match.quoted"), expression.textRange, text, caret = 0, reindent = true)
    }
}

/** A `match` of a pattern and `_` to an `if let`. */
class MatchToIfLetIntention : RattleIntention(RattleBundle.message("intentions.replace.match.with.if.let")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        if (leaf.node.elementType !== RtTokens.MATCH) return null
        val expression = leaf.node.treeParent?.takeIf { it.elementType === RtElementTypes.MATCH_EXPR } ?: return null
        val kids = Tree.kids(expression)
        if (kids.size != 3 || kids[0] !== leaf.node || kids[2].elementType !== RtElementTypes.MATCH_BODY) return null
        if (Tree.hasComment(kids[2])) return null
        val arms = Tree.kids(kids[2]).filter { it.elementType === RtElementTypes.MATCH_ARM }
        if (arms.size != 2 || Tree.kids(kids[2]).size != 4) return null
        val parts = arms.map { arm ->
            val of = Tree.kids(arm)
            // A pattern, `=>`, a body, and perhaps a comma.
            if (of.size !in 3..4 || of[1].elementType !== RtTokens.FAT_ARROW || !Tree.isExpression(of[2])) return null
            of
        }
        if (parts[1][0].elementType !== RtElementTypes.WILDCARD_PAT || parts[0][0].elementType === RtElementTypes.WILDCARD_PAT) return null
        val indent = Tree.indentAt(file, expression.startOffset)
        fun block(body: ASTNode): String =
            if (body.elementType === RtElementTypes.BLOCK_EXPR && Tree.kids(body).size == 1) body.text
            else "{\n" + indent + Tree.STEP + body.text + "\n" + indent + "}"
        val last = parts[1][2]
        val empty = last.elementType === RtElementTypes.UNIT_EXPR ||
            last.elementType === RtElementTypes.BLOCK_EXPR && Tree.kids(last).singleOrNull()?.let { Tree.kids(it).size == 2 && !Tree.hasComment(it) } == true
        val text = "if let " + parts[0][0].text + " = " + kids[1].text + " " + block(parts[0][2]) + if (empty) "" else " else " + block(last)
        return Change(RattleBundle.message("intentions.replace.match.with.if.let.quoted"), expression.textRange, text, caret = 0, reindent = true)
    }
}

/** The arms for the variants of an enum that a `match` has none for. */
class AddRemainingArmsIntention : RattleIntention(RattleBundle.message("intentions.add.the.remaining.match.arms")) {
    private class Seen(val names: MutableSet<String> = HashSet(), var prefix: String? = null, var enum: RtEnumItem? = null, var all: Boolean = false)

    private fun see(pattern: ASTNode, seen: Seen, guarded: Boolean) {
        when (pattern.elementType) {
            RtElementTypes.OR_PAT, RtElementTypes.PAREN_PAT, RtElementTypes.REF_PAT ->
                Tree.kids(pattern).filter { it.elementType in RtElementTypes.PATTERNS }.forEach { see(it, seen, guarded) }
            RtElementTypes.PATH_PAT, RtElementTypes.TUPLE_STRUCT_PAT, RtElementTypes.STRUCT_PAT -> {
                val path = pattern.findChildByType(RtElementTypes.PATH)?.psi as? RtPath ?: return
                val variant = RtPathResolver.resolve(path).filterIsInstance<RtEnumVariant>().firstOrNull()
                if (variant != null && seen.enum == null) seen.enum = variant.enum
                if (seen.prefix == null) seen.prefix = path.qualifier?.let { it.text + "::" } ?: ""
                if (!guarded) path.referenceName?.let { seen.names += it }
            }
            RtElementTypes.BINDING_PAT -> {
                // A bare name is a variant that is imported, or a variable that takes anything.
                val name = pattern.text
                if (name.firstOrNull()?.isUpperCase() == true) {
                    if (seen.prefix == null) seen.prefix = ""
                    if (!guarded) seen.names += name
                } else if (!guarded) {
                    seen.all = true
                }
            }
            RtElementTypes.WILDCARD_PAT -> if (!guarded) seen.all = true
        }
    }

    override fun change(file: RtFile, leaf: PsiElement): Change? {
        if (leaf.node.elementType !== RtTokens.MATCH) return null
        val expression = leaf.node.treeParent?.takeIf { it.elementType === RtElementTypes.MATCH_EXPR } ?: return null
        val kids = Tree.kids(expression)
        if (kids.size != 3 || kids[2].elementType !== RtElementTypes.MATCH_BODY) return null
        val body = Tree.kids(kids[2])
        if (body.size < 2 || body.last().elementType !== RtTokens.RBRACE) return null
        val seen = Seen()
        for (arm in body.filter { it.elementType === RtElementTypes.MATCH_ARM }) {
            val of = Tree.kids(arm)
            val pattern = of.firstOrNull { it.elementType in RtElementTypes.PATTERNS } ?: continue
            see(pattern, seen, guarded = of.any { it.elementType === RtElementTypes.MATCH_GUARD })
        }
        if (seen.all) return null
        val enum = RtInference.typeOf(kids[1].psi, RtResolveContext()) as? RtEnumItem ?: seen.enum ?: return null
        val missing = enum.variants.filter { it.name != null && it.name !in seen.names }
        if (missing.isEmpty()) return null
        val prefix = seen.prefix ?: (enum.name + "::")
        val indent = Tree.indentAt(file, body.last().startOffset)
        val text = StringBuilder()
        val before = body[body.size - 2]
        if (before.elementType === RtElementTypes.MATCH_ARM) {
            val last = Tree.kids(before).last()
            if (last.elementType !== RtTokens.COMMA && last.elementType !== RtElementTypes.BLOCK_EXPR) text.append(',')
        }
        for (variant in missing) {
            val fields = when {
                variant.node.findChildByType(RtElementTypes.TUPLE_FIELDS) != null -> "(..)"
                variant.node.findChildByType(RtElementTypes.NAMED_FIELDS) != null -> " { .. }"
                else -> ""
            }
            text.append('\n').append(indent).append(Tree.STEP).append(prefix).append(variant.name).append(fields).append(" => todo!(),")
        }
        text.append('\n').append(indent)
        return Change(RattleBundle.message("intentions.add.remaining.arms"), TextRange(before.textRange.endOffset, body.last().startOffset), text.toString(), reindent = true)
    }
}

private val ITEMS_WITH_VISIBILITY = setOf(
    RtElementTypes.FUNCTION, RtElementTypes.STRUCT_ITEM, RtElementTypes.ENUM_ITEM, RtElementTypes.TRAIT_ITEM,
    RtElementTypes.TYPE_ALIAS, RtElementTypes.CONSTANT, RtElementTypes.STATIC_ITEM, RtElementTypes.MOD_ITEM,
    RtElementTypes.MOD_DECL, RtElementTypes.USE_ITEM, RtElementTypes.NAMED_FIELD,
)

private val ITEM_WORDS = setOf(
    RtTokens.FN, RtTokens.STRUCT, RtTokens.ENUM, RtTokens.TRAIT, RtTokens.TYPE, RtTokens.CONST, RtTokens.STATIC,
    RtTokens.MOD, RtTokens.USE, RtTokens.IDENTIFIER,
)

/** The item or field whose word or name a token is, if it may be `pub`. */
private fun withVisibility(leaf: PsiElement): ASTNode? {
    var item = leaf.node.treeParent ?: return null
    if (item.elementType === RtElementTypes.VISIBILITY && leaf.node.elementType === RtTokens.PUB) {
        item = item.treeParent ?: return null
        if (item.elementType !in ITEMS_WITH_VISIBILITY) return null
    } else if (item.elementType !in ITEMS_WITH_VISIBILITY || leaf.node.elementType !in ITEM_WORDS) {
        return null
    }
    val holder = item.treeParent ?: return null
    when (holder.elementType) {
        // A statement of a body is seen by that body alone.
        RtElementTypes.BLOCK -> return null
        RtElementTypes.MEMBERS -> {
            val owner = holder.treeParent
            if (owner?.elementType === RtElementTypes.TRAIT_ITEM) return null
            if (owner?.elementType === RtElementTypes.IMPL_ITEM && owner.findChildByType(RtElementTypes.TRAIT_REF) != null) return null
        }
        RtElementTypes.NAMED_FIELDS -> if (holder.treeParent?.elementType === RtElementTypes.ENUM_VARIANT) return null
    }
    return item
}

/** The first token of an item after its attributes. */
private fun head(item: ASTNode): ASTNode? = Tree.kids(item).firstOrNull { it.elementType !== RtElementTypes.OUTER_ATTR }

class MakePublicIntention : RattleIntention(RattleBundle.message("intentions.make.public")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val item = withVisibility(leaf) ?: return null
        val head = head(item) ?: return null
        if (head.elementType === RtElementTypes.VISIBILITY) {
            return if (head.text == "pub") null else Change(RattleBundle.message("intentions.make.public"), head.textRange, "pub")
        }
        return Change(RattleBundle.message("intentions.make.public"), TextRange(head.startOffset, head.startOffset), "pub ")
    }
}

class MakePrivateIntention : RattleIntention(RattleBundle.message("intentions.make.private")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val item = withVisibility(leaf) ?: return null
        val kids = Tree.kids(item)
        val at = kids.indexOfFirst { it.elementType === RtElementTypes.VISIBILITY }
        if (at < 0 || at + 1 >= kids.size) return null
        return Change(RattleBundle.message("intentions.make.private"), TextRange(kids[at].startOffset, kids[at + 1].startOffset), "")
    }
}

private val LISTS = setOf(
    RtElementTypes.VALUE_ARGUMENT_LIST, RtElementTypes.VALUE_PARAMETER_LIST, RtElementTypes.ARRAY_EXPR, RtElementTypes.TUPLE_EXPR,
    RtElementTypes.USE_GROUP, RtElementTypes.STRUCT_LITERAL_BODY, RtElementTypes.TUPLE_FIELDS, RtElementTypes.TUPLE_TYPE,
    RtElementTypes.TUPLE_PAT,
)

private val LIST_ENDS = setOf(RtElementTypes.BLOCK, RtElementTypes.MATCH_BODY, RtElementTypes.MEMBERS, RtElementTypes.TOKEN_TREE)

private val OPENERS = mapOf(RtTokens.LPAREN to RtTokens.RPAREN, RtTokens.LBRACKET to RtTokens.RBRACKET, RtTokens.LBRACE to RtTokens.RBRACE)

private class ListAt(val node: ASTNode, val elements: List<String>)

/** The nearest list around a token, with the texts of its elements. */
private fun listAt(file: RtFile, leaf: PsiElement): ListAt? {
    var node: ASTNode? = leaf.node.treeParent
    while (node != null && node.elementType !in LISTS) {
        if (node.elementType in LIST_ENDS) return null
        node = node.treeParent
    }
    if (node == null || Tree.hasComment(node)) return null
    val kids = Tree.kids(node)
    if (kids.size < 3 || OPENERS[kids.first().elementType] !== kids.last().elementType) return null
    val text = file.viewProvider.contents
    val elements = ArrayList<String>()
    var first: ASTNode? = null
    var last: ASTNode? = null
    for (kid in kids.subList(1, kids.size - 1)) {
        if (kid.elementType === RtTokens.COMMA) {
            elements += text.subSequence((first ?: return null).startOffset, last!!.textRange.endOffset).toString()
            first = null
        } else {
            if (first == null) first = kid
            last = kid
        }
    }
    if (first != null) elements += text.subSequence(first.startOffset, last!!.textRange.endOffset).toString()
    return if (elements.size >= 2) ListAt(node, elements) else null
}

/** `f(a, b)` to a line for each argument. */
class ChopListIntention : RattleIntention(RattleBundle.message("intentions.put.the.elements.of.a.list.on.separate.lines")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val list = listAt(file, leaf) ?: return null
        if (list.node.textContains('\n')) return null
        val indent = Tree.indentAt(file, list.node.startOffset)
        val text = StringBuilder(list.node.firstChildNode.text)
        for (element in list.elements) {
            text.append('\n').append(indent).append(Tree.STEP).append(element)
            // Nothing follows the `..rest` of a struct's literal.
            if (!(element.startsWith("..") && list.node.elementType === RtElementTypes.STRUCT_LITERAL_BODY)) text.append(',')
        }
        text.append('\n').append(indent).append(list.node.lastChildNode.text)
        return Change(RattleBundle.message("intentions.put.elements.on.separate.lines"), list.node.textRange, text.toString(), reindent = true)
    }
}

/** A list of several lines to one line. */
class JoinListIntention : RattleIntention(RattleBundle.message("intentions.put.the.elements.of.a.list.on.one.line")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val list = listAt(file, leaf) ?: return null
        if (!list.node.textContains('\n') || list.elements.any { '\n' in it }) return null
        val pad = if (list.node.elementType === RtElementTypes.STRUCT_LITERAL_BODY) " " else ""
        val text = list.node.firstChildNode.text + pad + list.elements.joinToString(", ") + pad + list.node.lastChildNode.text
        return Change(RattleBundle.message("intentions.put.elements.on.one.line"), list.node.textRange, text)
    }
}

/** The function whose `fn` or name a token is. */
private fun functionAt(leaf: PsiElement): ASTNode? {
    val function = leaf.node.treeParent?.takeIf { it.elementType === RtElementTypes.FUNCTION } ?: return null
    return if (leaf.node.elementType === RtTokens.FN || leaf.node.elementType === RtTokens.IDENTIFIER) function else null
}

abstract class AddClauseIntention(private val word: String, private val keyword: IElementType) : RattleIntention(RattleBundle.message("intentions.add.a.clause.to.a.function")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val function = functionAt(leaf) ?: return null
        // A method of a trait's impl has the trait's contract.
        val owner = function.treeParent?.treeParent
        if (owner?.elementType === RtElementTypes.IMPL_ITEM && owner.findChildByType(RtElementTypes.TRAIT_REF) != null) return null
        val kids = Tree.kids(function)
        val end = kids.last()
        if (end.elementType !== RtElementTypes.BLOCK && end.elementType !== RtTokens.SEMICOLON) return null
        val last = kids[kids.size - 2]
        val clauses = kids.filter { it.elementType === RtElementTypes.CLAUSE }
        // A `requires` goes with the others, before what the function promises.
        val after = if (keyword === RtTokens.REQUIRES) {
            clauses.lastOrNull { it.firstChildNode.elementType === RtTokens.REQUIRES }
                ?: clauses.firstOrNull()?.let { kids[kids.indexOf(it) - 1] } ?: last
        } else {
            last
        }
        val indent = Tree.indentAt(file, (head(function) ?: return null).startOffset)
        val clause = "\n" + indent + Tree.STEP + word + " {  }"
        val caret = clause.length - 2
        val title = RattleBundle.message("intentions.add", word)
        if (after !== last) return Change(title, TextRange(after.textRange.endOffset, after.textRange.endOffset), clause, caret)
        // The body's brace goes below the clauses.
        val tail = if (end.elementType === RtElementTypes.BLOCK) "\n" + indent else ""
        return Change(title, TextRange(last.textRange.endOffset, end.startOffset), clause + tail, caret)
    }
}

class AddRequiresIntention : AddClauseIntention("requires", RtTokens.REQUIRES)

class AddEnsuresIntention : AddClauseIntention("ensures", RtTokens.ENSURES)

/** `ensures { .. }` to `ensures name { .. }`, with the name to type over. */
class NameClauseIntention : RattleIntention(RattleBundle.message("intentions.name.a.clause")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val type = leaf.node.elementType
        if (type !== RtTokens.REQUIRES && type !== RtTokens.ENSURES) return null
        val clause = leaf.node.treeParent?.takeIf { it.elementType === RtElementTypes.CLAUSE } ?: return null
        val kids = Tree.kids(clause)
        if (kids.size != 2 || kids[0] !== leaf.node || kids[1].elementType !== RtElementTypes.ANTT_BLOCK) return null
        val end = leaf.textRange.endOffset
        return Change(RattleBundle.message("intentions.name.the.clause"), TextRange(end, end), " name", caret = 1, selected = 4)
    }
}

/** `#[derive(Drop)]` for a type that has to be used up without it. */
class AddDeriveDropIntention : RattleIntention(RattleBundle.message("intentions.add.derive.drop")) {
    private val word = Regex("""[A-Za-z_][A-Za-z_0-9]*""")

    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val item = leaf.node.treeParent ?: return null
        if (item.elementType !== RtElementTypes.STRUCT_ITEM && item.elementType !== RtElementTypes.ENUM_ITEM) return null
        val type = leaf.node.elementType
        if (type !== RtTokens.STRUCT && type !== RtTokens.ENUM && type !== RtTokens.IDENTIFIER) return null
        val name = item.findChildByType(RtTokens.IDENTIFIER)?.text ?: return null
        val attributes = Tree.kids(item).filter { it.elementType === RtElementTypes.OUTER_ATTR }.mapNotNull { it.psi as? RtAttribute }
        var derive: RtMeta? = null
        for (attribute in attributes) {
            val meta = attribute.meta as? RtMeta ?: continue
            if (meta.metaName != "derive" && meta.metaName != "derive_where") continue
            val names = word.findAll(meta.arguments?.text.orEmpty()).map { it.value }.toSet()
            // A `Copy` type is never used up.
            if ("Drop" in names || "Copy" in names) return null
            if (meta.metaName == "derive" && derive == null) derive = meta
        }
        // A destructor of the type's own stands for the derive.
        val written = PsiTreeUtil.findChildrenOfType(file, RtImplItem::class.java).any { impl ->
            impl.traitPath?.referenceName == "Drop" && word.find(impl.selfType?.text.orEmpty())?.value == name
        }
        if (written) return null
        val title = RattleBundle.message("intentions.add.derive.drop.quoted")
        val arguments = derive?.arguments
        if (arguments != null) {
            val kids = Tree.kids(arguments.node)
            if (kids.size < 2 || kids.last().elementType !== RtTokens.RPAREN) return null
            val before = kids[kids.size - 2]
            val text = when (before.elementType) {
                RtTokens.LPAREN -> "Drop"
                RtTokens.COMMA -> " Drop"
                else -> ", Drop"
            }
            return Change(title, TextRange(before.textRange.endOffset, kids.last().startOffset), text)
        }
        val head = head(item) ?: return null
        return Change(title, TextRange(head.startOffset, head.startOffset), "#[derive(Drop)]\n" + Tree.indentAt(file, head.startOffset))
    }
}
