package ai.dev.tools.rattle.macros

import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElement
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtMacroRules
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.resolve.RtPathResolver
import ai.dev.tools.rattle.resolve.RtReference
import ai.dev.tools.rattle.resolve.RtResolveContext
import com.intellij.lang.ASTNode
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.PsiReference
import com.intellij.psi.TokenType
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil

/**
 * A name among the arguments of a macro's call. It means what it means in the code that the macro
 * writes with it: the thing that it refers to there, or the thing that it is the name of there.
 */
class RtMacroArgumentReference(tree: RtElement, range: TextRange) : RtReference<RtElement>(tree, range) {
    /** A name in a format string, as the `count` of `"{count} left"`, is a part of the string's token. */
    private val isInText: Boolean get() = nameToken?.node?.elementType === RtTokens.STRING_LITERAL

    override fun handleElementRename(newName: String): PsiElement {
        if (!isInText) return super.handleElementRename(newName)
        val token = nameToken?.node as? com.intellij.psi.impl.source.tree.LeafElement ?: return element
        val inToken = rangeInElement.shiftLeft(token.startOffset - element.node.startOffset)
        token.replaceWithText(inToken.replace(token.text, newName))
        return element
    }

    override fun resolveNow(context: RtResolveContext): List<PsiElement> {
        val call = PsiTreeUtil.findFirstParent(element, true) { RtMacroExpansions.isCall(it) } ?: return emptyList()
        val expansion = RtMacroExpansions.of(call) ?: return emptyList()
        val origin = element.textRange.startOffset + rangeInElement.startOffset
        val found = LinkedHashSet<PsiElement>()
        for (offset in expansion.placesOf(origin)) {
            val leaf = expansion.file.findElementAt(offset) ?: continue
            val owner = leaf.parent
            if (owner is RtNamedElement && (owner as? PsiNameIdentifierOwner)?.nameIdentifier === leaf) {
                if (owner !is RtBindingPat || owner.isDeclaration) {
                    found += owner
                    continue
                }
            }
            val reference = expansion.file.findReferenceAt(offset) ?: continue
            if (reference is PsiPolyVariantReference) {
                reference.multiResolve(false).mapNotNullTo(found) { it.element }
            } else {
                reference.resolve()?.let { found += it }
            }
        }
        return found.toList()
    }
}

/**
 * A name in what a rule of a `macro_rules!` writes. It is looked up where the macro is defined, which is
 * where an item's name is looked up whoever calls the macro; a call may still give it another meaning.
 */
class RtMacroRulesReference(tree: RtElement, range: TextRange) : RtReference<RtElement>(tree, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> {
        val rules = element.parent as? RtMacroRules ?: return emptyList()
        val token = nameToken?.node ?: return emptyList()
        val path = StringBuilder(token.text)
        // The names before it, as in `a::b::name` and `$crate::name`.
        var before = previous(token)
        while (before != null && before.elementType === RtTokens.COLON_COLON) {
            val segment = previous(before) ?: break
            val type = segment.elementType
            if (type !== RtTokens.IDENTIFIER && type !== RtTokens.CRATE && type !== RtTokens.SELF_VALUE && type !== RtTokens.SELF_TYPE && type !== RtTokens.SUPER) break
            path.insert(0, segment.text + "::")
            before = previous(segment)
        }
        val isMacro = next(token)?.elementType === RtTokens.BANG
        val text = "fn expansion() {\n$path${if (isMacro) "!()" else ""};\n}"
        val file = PsiFileFactory.getInstance(element.project).createFileFromText("rules.rt", RattleLanguage, text, false, false) as? RtFile
            ?: return emptyList()
        // What it holds is read as if it stood where the macro does.
        file.putUserData(RtMacroExpansions.EXPANDED_FROM, rules)
        file.putUserData(RtMacroExpansions.KIND, RtExpansionKind.EXPRESSION)
        val written = PsiTreeUtil.collectElementsOfType(file, RtPath::class.java).firstOrNull { it.parent !is RtPath } ?: return emptyList()
        return RtPathResolver.resolve(written, context)
    }

    private fun previous(node: ASTNode): ASTNode? = generateSequence(node.treePrev) { it.treePrev }.firstOrNull(::isCode)

    private fun next(node: ASTNode): ASTNode? = generateSequence(node.treeNext) { it.treeNext }.firstOrNull(::isCode)

    private fun isCode(node: ASTNode): Boolean = node.elementType !== TokenType.WHITE_SPACE && node.elementType !in RtTokens.COMMENTS
}

object RtMacroReferences {
    private val NONE = PsiReference.EMPTY_ARRAY

    /** The references of the names in the outermost brackets of a call's arguments or of a macro's rules. */
    fun of(tree: RtElement): Array<PsiReference> {
        val parent = tree.parent ?: return NONE
        if (parent !is RtMacroRules && !RtMacroExpansions.isCall(parent)) return NONE
        return CachedValuesManager.getCachedValue(tree) {
            val found = ArrayList<PsiReference>()
            val start = tree.node.startOffset
            if (parent is RtMacroRules) {
                // The rules are `(what is matched) => { what is written }`, and only the second has names of the code.
                var child = tree.node.firstChildNode
                var afterArrow = false
                while (child != null) {
                    if (child.elementType === RtTokens.FAT_ARROW) afterArrow = true
                    if (child.elementType === RtElementTypes.TOKEN_TREE) {
                        if (afterArrow) written(tree, child, start, found)
                        afterArrow = false
                    }
                    child = child.treeNext
                }
            } else {
                names(tree.node) { found += RtMacroArgumentReference(tree, it.textRange.shiftLeft(start)) }
                texts(tree.node) { found += inText(tree, it) }
            }
            CachedValueProvider.Result.create(found.toTypedArray(), PsiModificationTracker.MODIFICATION_COUNT)
        }.clone()
    }

    /** `{name}` and `{name:?}` in a format string, which name a variable around the call. */
    private val CAPTURED = Regex("(?<!\\{)(?:\\{\\{)*\\{\\s*([\\p{L}_][\\p{L}\\p{N}_]*)\\s*[:}]")

    private fun inText(holder: RtElement, token: ASTNode): List<PsiReference> {
        if (!token.textContains('{')) return emptyList()
        val shift = token.startOffset - holder.node.startOffset
        return CAPTURED.findAll(token.text).map { RtMacroArgumentReference(holder, it.groups[1]!!.range.let { range -> TextRange(range.first, range.last + 1) }.shiftRight(shift)) }.toList()
    }

    /** The references of the names in a string among a call's arguments, where those are plain expressions. */
    fun ofText(literal: RtElement): Array<PsiReference> {
        val token = literal.node.findChildByType(RtTokens.STRING_LITERAL) ?: return NONE
        if (literal.parent?.node?.elementType !== RtElementTypes.MACRO_ARGUMENTS) return NONE
        return inText(literal, token).toTypedArray()
    }

    private fun texts(node: ASTNode, consumer: (ASTNode) -> Unit) {
        var child = node.firstChildNode
        while (child != null) {
            if (child.elementType === RtTokens.STRING_LITERAL) consumer(child) else if (child.firstChildNode != null) texts(child, consumer)
            child = child.treeNext
        }
    }

    private fun written(tree: RtElement, body: ASTNode, start: Int, found: MutableList<PsiReference>) {
        names(body) { name ->
            val before = generateSequence(name.treePrev) { it.treePrev }.firstOrNull { it.elementType !== TokenType.WHITE_SPACE }
            val after = generateSequence(name.treeNext) { it.treeNext }.firstOrNull { it.elementType !== TokenType.WHITE_SPACE }
            // `$name` is the macro's variable, `.name` a field or a method, and `name:` after a `$` its kind.
            val type = before?.elementType
            if (type === RtTokens.DOLLAR || type === RtTokens.DOT || type === RtTokens.FN || type === RtTokens.LET) return@names
            if (type === RtTokens.COLON && after?.elementType === RtTokens.RPAREN) return@names
            found += RtMacroRulesReference(tree, name.textRange.shiftLeft(start))
        }
    }

    private fun names(node: ASTNode, consumer: (ASTNode) -> Unit) {
        var child = node.firstChildNode
        while (child != null) {
            if (child.elementType === RtTokens.IDENTIFIER) consumer(child) else if (child.firstChildNode != null) names(child, consumer)
            child = child.treeNext
        }
    }
}
