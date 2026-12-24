package ai.dev.tools.rattle.ssr

import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.types.RtTy
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.structuralsearch.MatchVariableConstraint
import com.intellij.structuralsearch.impl.matcher.MatchContext
import com.intellij.structuralsearch.impl.matcher.predicates.MatchPredicate
import java.util.regex.PatternSyntaxException

/**
 * The filter "Type" of a template's variable: what the variable took has to be an expression of one of
 * the types that are named. A type is named as the code writes it (`Option<u8>`, `&mut Point`), or by
 * its name alone (`Option` is every `Option<..>`), or, as a regular expression, by all of its text. An
 * expression whose type isn't known is of no type that is named.
 */
class RattleExpressionTypePredicate private constructor(
    private val names: Set<String>,
    private val pattern: Regex?,
    private val isInverted: Boolean,
) : MatchPredicate() {
    override fun match(match: PsiElement, start: Int, end: Int, context: MatchContext): Boolean {
        val expression = expressionOf(match) ?: return false
        val type = RtTyping.typeOf(expression)
        return type.isKnown && isNamed(type) != isInverted
    }

    private fun isNamed(type: RtTy): Boolean {
        val text = type.render()
        if (pattern != null) return pattern.matches(text)
        return plain(text) in names || (type is RtTy.Adt && type.item.name in names)
    }

    companion object {
        fun of(constraint: MatchVariableConstraint): RattleExpressionTypePredicate? {
            if (constraint.isRegexExprType) {
                val text = constraint.nameOfExprType.ifEmpty { return null }
                val pattern = try {
                    Regex(text)
                } catch (_: PatternSyntaxException) {
                    return null
                }
                return RattleExpressionTypePredicate(emptySet(), pattern, constraint.isInvertExprType)
            }
            val names = constraint.expressionTypes.split('|').mapTo(HashSet()) { plain(it) }.filter { it.isNotEmpty() }.toSet()
            return if (names.isEmpty()) null else RattleExpressionTypePredicate(names, null, constraint.isInvertExprType)
        }

        /** A type's text with no spaces but the ones between words: `Map<K,V>` and `Map<K, V>` are one. */
        private fun plain(text: String): String = text.trim().replace(Regex("""\s*([<>,()\[\];&*])\s*"""), "$1")

        /**
         * The expression that a node is all of: the matcher hands over the innermost node of a text, as
         * the name of `x`, and the type is of the outermost expression with that text.
         */
        fun expressionOf(element: PsiElement): PsiElement? {
            var found: PsiElement? = null
            var current: PsiElement? = element
            val range = element.textRange
            while (current != null && current !is PsiFile && current.textRange == range) {
                if (RtElementTypes.EXPRESSIONS.contains(current.node.elementType)) found = current
                current = current.parent
            }
            return found
        }
    }
}
