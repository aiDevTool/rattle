package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElement
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtPsiFactory
import ai.dev.tools.rattle.psi.RtUseTree
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.PsiReference
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.resolve.ResolveCache

/** A name in Rattle code that refers to a declaration. */
abstract class RtReference<T : PsiElement>(element: T, range: TextRange) : PsiPolyVariantReferenceBase<T>(element, range, true) {
    protected abstract fun resolveNow(context: RtResolveContext): List<PsiElement>

    final override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> =
        ResolveCache.getInstance(element.project).resolveWithCaching(this, RESOLVER, false, false)

    /** The token of the name. */
    val nameToken: PsiElement? get() = element.findElementAt(rangeInElement.startOffset)

    override fun handleElementRename(newName: String): PsiElement {
        val token = nameToken ?: return element
        val type = token.node.elementType
        // `Self`, `self`, `crate` and `super` stay as they are, whatever the thing that they name is called.
        if (type !== RtTokens.IDENTIFIER && type !== RtTokens.LIFETIME) return element
        if (!namesTarget(token, newName)) return element
        return rename(token, newName)
    }

    /** A name that reaches its target through `use a as b` keeps the alias. */
    private fun namesTarget(token: PsiElement, newName: String): Boolean {
        val written = token.text.removePrefix("r#")
        val targets = multiResolve(false).mapNotNull { it.element }
        if (targets.isEmpty() || targets.any { it is PsiFile }) return true
        return targets.any { target -> (target as? PsiNamedElement)?.name.let { it == written || it == newName } }
    }

    protected open fun rename(token: PsiElement, newName: String): PsiElement {
        val replacement = if (token.node.elementType === RtTokens.LIFETIME) {
            RtPsiFactory.createLifetime(element.project, newName)
        } else {
            RtPsiFactory.createIdentifier(element.project, newName)
        }
        token.replace(replacement)
        return element
    }

    override fun getVariants(): Array<Any> = emptyArray()

    override fun equals(other: Any?): Boolean =
        other is RtReference<*> && other.javaClass === javaClass && other.element === element && other.rangeInElement == rangeInElement

    override fun hashCode(): Int = element.hashCode() * 31 + rangeInElement.hashCode()

    companion object {
        private val RESOLVER = ResolveCache.PolyVariantResolver<RtReference<*>> { reference, _ ->
            reference.resolveNow(RtResolveContext()).filter { it.isValid }.map(::PsiElementResolveResult).toTypedArray()
        }
    }
}

class RtPathReference(path: RtPath, range: TextRange) : RtReference<RtPath>(path, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> = RtPathResolver.resolve(element, context)
}

class RtUseReference(tree: RtUseTree, range: TextRange) : RtReference<RtUseTree>(tree, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> = RtUseResolver.targets(element, context)
}

/** A lone name of a pattern that is a constant, a variant or a struct, as `None` is. */
class RtConstantPatternReference(binding: RtBindingPat, range: TextRange) : RtReference<RtBindingPat>(binding, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> = element.constants
}

/** The `x` of `value.x`. */
class RtFieldReference(expression: RtElement, range: TextRange) : RtReference<RtElement>(expression, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> = RtInference.field(element, context)
}

/** The `push` of `value.push(1)`. */
class RtMethodReference(expression: RtElement, range: TextRange) : RtReference<RtElement>(expression, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> = RtInference.method(element, context)
}

/** The `x` of `Point { x: 1 }`, and of `Point { x }`, where the same word is also a variable. */
class RtLiteralFieldReference(field: RtElement, range: TextRange, private val isShorthand: Boolean) :
    RtReference<RtElement>(field, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> = RtInference.fieldOfLiteral(element, context)

    override fun rename(token: PsiElement, newName: String): PsiElement {
        if (!isShorthand) return super.rename(token, newName)
        return element.replace(RtPsiFactory.createLiteralField(element.project, "${RtPsiFactory.spell(newName)}: ${token.text}"))
    }
}

/** The variable that `Point { x }` takes the field's value from. */
class RtShorthandValueReference(field: RtElement, range: TextRange) : RtReference<RtElement>(field, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> {
        val name = nameToken?.text?.removePrefix("r#") ?: return emptyList()
        return RtLexicalScope.resolve(element, name, RtNamespace.VALUES_ONLY, context)
    }

    override fun rename(token: PsiElement, newName: String): PsiElement =
        element.replace(RtPsiFactory.createLiteralField(element.project, "${token.text}: ${RtPsiFactory.spell(newName)}"))
}

/** The `x` of the patterns `Point { x: a }` and `Point { x }`. */
class RtPatternFieldReference(field: RtElement, range: TextRange, val isShorthand: Boolean) :
    RtReference<RtElement>(field, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> = RtInference.fieldOfPattern(element, context)

    override fun rename(token: PsiElement, newName: String): PsiElement {
        if (!isShorthand) return super.rename(token, newName)
        // `Point { ref x }` becomes `Point { name: ref x }`, since the variable keeps its name.
        return element.replace(RtPsiFactory.createFieldPattern(element.project, "${RtPsiFactory.spell(newName)}: ${element.text}"))
    }
}

/** The `'outer` of `break 'outer`. */
class RtLabelReference(element: RtElement, range: TextRange) : RtReference<RtElement>(element, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> {
        val token = nameToken ?: return emptyList()
        return RtLexicalScope.resolve(token, token.text, RtNamespace.LABELS_ONLY, context)
    }
}

/** A lifetime that is used, as the `'a` of `&'a str`. */
class RtLifetimeReference(element: RtElement, range: TextRange) : RtReference<RtElement>(element, range) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> {
        val token = nameToken ?: return emptyList()
        return RtLexicalScope.resolve(token, token.text, RtNamespace.LIFETIMES_ONLY, context)
    }
}

object RtReferences {
    private val NONE = PsiReference.EMPTY_ARRAY

    private fun rangeOf(token: PsiElement?): TextRange? = token?.textRangeInParent

    /** The lifetimes that mean something fixed, and so refer to nothing. */
    private val FIXED_LIFETIMES = setOf("'static", "'_")

    fun of(element: RtElement): Array<PsiReference> {
        val node = element.node
        when (node.elementType) {
            RtElementTypes.PATH -> {
                val path = element as RtPath
                // An attribute's name is no item's.
                if (path.parent?.node?.elementType === RtElementTypes.META) return NONE
                val range = rangeOf(path.referenceNameElement) ?: return NONE
                return arrayOf(RtPathReference(path, range))
            }
            RtElementTypes.USE_TREE -> {
                val tree = element as RtUseTree
                val range = rangeOf(tree.nameElement) ?: return NONE
                return arrayOf(RtUseReference(tree, range))
            }
            RtElementTypes.BINDING_PAT -> {
                val binding = element as RtBindingPat
                if (binding.isDeclaration) return NONE
                val range = rangeOf(binding.nameIdentifier) ?: return NONE
                return arrayOf(RtConstantPatternReference(binding, range))
            }
            RtElementTypes.FIELD_EXPR -> {
                val range = rangeOf(node.findChildByType(RtTokens.IDENTIFIER)?.psi) ?: return NONE
                return arrayOf(RtFieldReference(element, range))
            }
            RtElementTypes.METHOD_CALL_EXPR -> {
                val range = rangeOf(node.findChildByType(RtTokens.IDENTIFIER)?.psi) ?: return NONE
                return arrayOf(RtMethodReference(element, range))
            }
            RtElementTypes.STRUCT_LITERAL_FIELD -> {
                val range = rangeOf(node.findChildByType(RtTokens.IDENTIFIER)?.psi) ?: return NONE
                val isShorthand = node.findChildByType(RtTokens.COLON) == null
                val field = RtLiteralFieldReference(element, range, isShorthand)
                return if (isShorthand) arrayOf(field, RtShorthandValueReference(element, range)) else arrayOf(field)
            }
            RtElementTypes.FIELD_PAT -> {
                val own = node.findChildByType(RtTokens.IDENTIFIER)?.psi
                if (own != null) return arrayOf(RtPatternFieldReference(element, own.textRangeInParent, false))
                if (node.findChildByType(RtTokens.COLON) != null) return NONE
                val name = RtInference.fieldPatternName(element) ?: return NONE
                val range = name.textRange.shiftLeft(element.textRange.startOffset)
                return arrayOf(RtPatternFieldReference(element, range, true))
            }
            RtElementTypes.BREAK_EXPR, RtElementTypes.CONTINUE_EXPR -> {
                val range = rangeOf(node.findChildByType(RtTokens.LIFETIME)?.psi) ?: return NONE
                return arrayOf(RtLabelReference(element, range))
            }
            RtElementTypes.ANTT_BLOCK -> return RtClauseReferences.of(element as ai.dev.tools.rattle.psi.RtAnttBlock)
            RtElementTypes.LIFETIME_PARAMETER, RtElementTypes.LABEL_DECL -> return NONE
            RtElementTypes.TOKEN_TREE -> return ai.dev.tools.rattle.macros.RtMacroReferences.of(element)
            RtElementTypes.LITERAL_EXPR -> return ai.dev.tools.rattle.macros.RtMacroReferences.ofText(element)
        }
        // Anything else that holds a lifetime's token uses that lifetime.
        var found: ArrayList<PsiReference>? = null
        var child = node.firstChildNode
        while (child != null) {
            if (child.elementType === RtTokens.LIFETIME && child.text !in FIXED_LIFETIMES) {
                if (found == null) found = ArrayList()
                found += RtLifetimeReference(element, child.psi.textRangeInParent)
            }
            child = child.treeNext
        }
        return found?.toTypedArray() ?: NONE
    }
}
