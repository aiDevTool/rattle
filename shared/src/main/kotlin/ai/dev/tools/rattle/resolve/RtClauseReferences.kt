package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.antt.lexer.AnttLexer
import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.psi.RtAnttBlock
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtClause
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtSelfParameter
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil

/**
 * The names of Rattle's code in the AnTT text of a clause: a function's parameters, `self`, its ghost
 * parameters, the variables around a closure or a `prove!`, and in a type's invariant its fields.
 *
 * The text is not parsed here. A name counts unless a `.` comes before it, as in `p.now`, or the text binds
 * it somewhere itself, with a `λ`, a `let` or a `(name : Type)`: then it is taken to be AnTT's own
 * everywhere in that text, which misses a usage at worst and never invents one.
 */
object RtClauseReferences {
    class Name(val range: TextRange, val name: String)

    private class Token(val type: IElementType, val start: Int, val end: Int)

    private val OPENERS = setOf(AnttTokens.LPAREN, AnttTokens.LBRACE, AnttTokens.LINSTANCE)

    /** `data` for `«data»`: the marks let a name be a word that AnTT reserves. */
    fun unmarked(text: String): String = if (text.length > 2 && text.startsWith("«") && text.endsWith("»")) text.substring(1, text.length - 1) else text

    /** How AnTT writes a name. */
    fun spell(name: String): String = if (name in AnttTokens.RESERVED_WORDS || name == "deriving") "«$name»" else name

    /** The names of a clause's text that may be Rattle's, with their places in the text. */
    fun names(code: CharSequence): List<Name> {
        val tokens = ArrayList<Token>()
        val lexer = AnttLexer()
        lexer.start(code, 0, code.length, 0)
        while (true) {
            val type = lexer.tokenType ?: break
            if (type !== AnttTokens.WHITE_SPACE && !AnttTokens.COMMENTS.contains(type)) tokens += Token(type, lexer.tokenStart, lexer.tokenEnd)
            lexer.advance()
        }
        fun text(token: Token): String = unmarked(code.subSequence(token.start, token.end).toString())
        val bound = HashSet<String>()
        for ((index, token) in tokens.withIndex()) {
            when {
                token.type === AnttTokens.LAMBDA -> {
                    var i = index + 1
                    while (i < tokens.size && tokens[i].type !== AnttTokens.DOT) {
                        if (tokens[i].type === AnttTokens.NAME) bound += text(tokens[i])
                        i++
                    }
                }
                token.type === AnttTokens.LET -> {
                    var i = index + 1
                    while (i < tokens.size && tokens[i].type !== AnttTokens.EQ && tokens[i].type !== AnttTokens.COLON) {
                        if (tokens[i].type === AnttTokens.NAME) bound += text(tokens[i])
                        i++
                    }
                }
                token.type in OPENERS -> {
                    // `(a b : T)`
                    var i = index + 1
                    while (i < tokens.size && tokens[i].type === AnttTokens.NAME) i++
                    if (i > index + 1 && i < tokens.size && tokens[i].type === AnttTokens.COLON) {
                        for (j in index + 1 until i) bound += text(tokens[j])
                    }
                }
                token.type === AnttTokens.BAR -> {
                    // `| pattern ↦ ..`
                    var i = index + 1
                    while (i < tokens.size && tokens[i].type !== AnttTokens.MAPS_TO && tokens[i].type !== AnttTokens.BAR) i++
                    if (i < tokens.size && tokens[i].type === AnttTokens.MAPS_TO) {
                        for (j in index + 1 until i) if (tokens[j].type === AnttTokens.NAME) bound += text(tokens[j])
                    }
                }
            }
        }
        val found = ArrayList<Name>()
        for ((index, token) in tokens.withIndex()) {
            if (token.type !== AnttTokens.NAME) continue
            if (index > 0 && tokens[index - 1].type === AnttTokens.DOT && tokens[index - 1].end == token.start) continue
            val name = text(token)
            if (name !in bound && isRattleName(name)) found += Name(TextRange(token.start, token.end), name)
        }
        return found
    }

    /** An AnTT name may be an operator or hold a `-`, which no name of Rattle's does. */
    private fun isRattleName(name: String): Boolean =
        (name[0] == '_' || name[0].isLetter()) && name.all { it == '_' || it.isLetterOrDigit() }

    private fun cachedNames(block: RtAnttBlock): List<Name> = CachedValuesManager.getCachedValue(block) {
        CachedValueProvider.Result.create(block.code?.let { names(it.text) }.orEmpty(), block)
    }

    /** What a name of the block's text means in the Rattle code around it. */
    fun resolve(block: RtAnttBlock, name: String, context: RtResolveContext): List<PsiElement> {
        val holder = block.parent ?: return emptyList()
        when (holder.node.elementType) {
            RtElementTypes.CLAUSE -> {
                // A `ghost limit: { ℕ }` beside it.
                val ghost = PsiTreeUtil.getChildrenOfTypeAsList(holder.parent, RtClause::class.java)
                    .firstOrNull { it !== holder && it.keyword == "ghost" && it.name == name }
                if (ghost != null) return listOf(ghost)
            }
            RtElementTypes.GHOST_FIELD -> {
                // A type's invariant is about its fields.
                return PsiTreeUtil.getChildrenOfTypeAsList(holder.parent, RtNamedElement::class.java)
                    .filter { it !== holder && it.name == name && it.node.elementType === RtElementTypes.NAMED_FIELD }
            }
            RtElementTypes.PROVE_EXPR -> {}
            else -> return emptyList()
        }
        if (name == "self") {
            val function = PsiTreeUtil.getParentOfType(block, ai.dev.tools.rattle.psi.RtFunction::class.java)
            return listOfNotNull(function?.selfParameter)
        }
        return RtLexicalScope.resolve(block, name, RtNamespace.VALUES_ONLY, context).filter { it is RtBindingPat || it is RtSelfParameter }
    }

    fun of(block: RtAnttBlock): Array<PsiReference> {
        val code = block.code ?: return PsiReference.EMPTY_ARRAY
        val holder = block.parent?.node?.elementType
        if (holder !== RtElementTypes.CLAUSE && holder !== RtElementTypes.GHOST_FIELD && holder !== RtElementTypes.PROVE_EXPR) {
            return PsiReference.EMPTY_ARRAY
        }
        val shift = code.startOffsetInParent
        return cachedNames(block).map { RtClauseNameReference(block, it.range.shiftRight(shift), it.name) }.toTypedArray()
    }
}

/** A name of Rattle's code in a clause's AnTT text. */
class RtClauseNameReference(block: RtAnttBlock, range: TextRange, private val name: String) : RtReference<RtAnttBlock>(block, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> = RtClauseReferences.resolve(element, name, context)

    override fun handleElementRename(newName: String): PsiElement {
        val code = element.code ?: return element
        val range = rangeInElement.shiftLeft(code.startOffsetInParent)
        val text = code.text
        if (range.endOffset > text.length) return element
        val changed = text.substring(0, range.startOffset) + RtClauseReferences.spell(newName.removePrefix("r#")) + text.substring(range.endOffset)
        (code.node as LeafElement).replaceWithText(changed)
        return element
    }
}
