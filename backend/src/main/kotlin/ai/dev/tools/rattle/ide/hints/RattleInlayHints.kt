package ai.dev.tools.rattle.ide.hints

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtValueParameter
import ai.dev.tools.rattle.resolve.RtPathResolver
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.types.RtTy
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.codeInsight.hints.declarative.HintColorKind
import com.intellij.codeInsight.hints.declarative.HintFormat
import com.intellij.codeInsight.hints.declarative.InlayHintsCollector
import com.intellij.codeInsight.hints.declarative.InlayHintsProvider
import com.intellij.codeInsight.hints.declarative.InlayTreeSink
import com.intellij.codeInsight.hints.declarative.InlineInlayPosition
import com.intellij.codeInsight.hints.declarative.SharedBypassCollector
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil

private fun firstExpression(element: PsiElement): PsiElement? = element.node.getChildren(RtElementTypes.EXPRESSIONS).firstOrNull()?.psi

/** A type that a hint can show: one that is known, and is more than a number with no suffix. */
private fun shown(type: RtTy): String? {
    if (!type.isKnown || type === RtTy.Integer || type === RtTy.Float || type === RtTy.Never) return null
    return type.render()
}

/** The types of the variables that are declared with none: `let total/*: usize*/ = items.len();`. */
class RattleTypeHintsProvider : InlayHintsProvider {
    override fun createCollector(file: PsiFile, editor: Editor): InlayHintsCollector? = if (file is RtFile) Collector else null

    private object Collector : SharedBypassCollector {
        override fun collectFromElement(element: PsiElement, sink: InlayTreeSink) {
            if (element !is RtBindingPat || !element.isDeclaration) return
            val name = element.nameIdentifier ?: return
            if (name.text.startsWith("_")) return
            if (hasWrittenType(element) || isPlain(element)) return
            val type = shown(RtTyping.typeOfBinding(element)) ?: return
            sink.addPresentation(InlineInlayPosition(name.textRange.endOffset, true), hintFormat = HintFormat.default) { text(": $type") }
        }

        /** Whether the code states the variable's type beside it. */
        private fun hasWrittenType(binding: RtBindingPat): Boolean {
            val holder = binding.parent ?: return true
            return when (holder.node.elementType) {
                RtElementTypes.LET_STMT, RtElementTypes.VALUE_PARAMETER ->
                    holder.node.getChildren(RtElementTypes.TYPES).isNotEmpty() ||
                        // A function's parameter with no type is unfinished code.
                        (holder is RtValueParameter && holder.parent?.parent is RtFunction)
                else -> false
            }
        }

        /** Whether what the variable gets says its type already, as in `let p = Point { .. }` and `let n = x as u8`. */
        private fun isPlain(binding: RtBindingPat): Boolean {
            val holder = binding.parent ?: return false
            if (holder.node.elementType !== RtElementTypes.LET_STMT) return false
            val value = firstExpression(holder) ?: return true
            return when (value.node.elementType) {
                // A number with no suffix doesn't say its type: `1` may be any integer. One with a suffix, a text and the like do.
                RtElementTypes.LITERAL_EXPR -> {
                    val token = value.node.firstChildNode
                    val isNumber = token?.elementType === RtTokens.INTEGER_LITERAL || token?.elementType === RtTokens.FLOAT_LITERAL
                    !isNumber || (RtTy.INTEGERS + RtTy.FLOATS).any { token!!.text.endsWith(it) }
                }
                RtElementTypes.STRUCT_LITERAL, RtElementTypes.CAST_EXPR, RtElementTypes.LAMBDA_EXPR -> true
                RtElementTypes.CALL_EXPR -> {
                    // `Stack::new()` and `Point(1, 2)` name their type.
                    val path = firstExpression(value)?.let { PsiTreeUtil.getChildOfType(it, RtPath::class.java) } ?: return false
                    val type = RtTyping.typeOfBinding(binding)
                    val named = (type as? RtTy.Adt)?.item?.name ?: return false
                    type.isComplete && (path.referenceName == named || (path.qualifier?.referenceName == named && path.referenceName in CONSTRUCTORS))
                }
                else -> false
            }
        }

        private val CONSTRUCTORS = setOf("new", "default", "empty")
    }
}

/** The names of the parameters that a call's arguments go to: `resize(/*width:*/ 4, /*height:*/ 2)`. */
class RattleParameterHintsProvider : InlayHintsProvider {
    override fun createCollector(file: PsiFile, editor: Editor): InlayHintsCollector? = if (file is RtFile) Collector else null

    private object Collector : SharedBypassCollector {
        private val FORMAT = HintFormat.default.withColorKind(HintColorKind.Parameter)

        override fun collectFromElement(element: PsiElement, sink: InlayTreeSink) {
            val type = element.node?.elementType
            if (type !== RtElementTypes.CALL_EXPR && type !== RtElementTypes.METHOD_CALL_EXPR) return
            val arguments = element.node.findChildByType(RtElementTypes.VALUE_ARGUMENT_LIST)?.getChildren(RtElementTypes.EXPRESSIONS).orEmpty()
            if (arguments.isEmpty()) return
            val context = RtResolveContext()
            val function: RtFunction
            var parameters: List<String?>
            if (type === RtElementTypes.METHOD_CALL_EXPR) {
                function = RtTyping.methodOf(element, context).firstOrNull()?.element as? RtFunction ?: return
                parameters = names(function)
            } else {
                val callee = firstExpression(element)?.takeIf { it.node.elementType === RtElementTypes.PATH_EXPR } ?: return
                val path = PsiTreeUtil.getChildOfType(callee, RtPath::class.java) ?: return
                function = RtPathResolver.resolve(path, context).firstOrNull() as? RtFunction ?: return
                parameters = names(function)
                // `Stack::push(&mut stack, 1)` gives the receiver first.
                if (function.isMethod) parameters = listOf<String?>(null) + parameters
            }
            // A lone argument of a function is named by the function, as in `Some(x)` and `sqrt(x)`.
            if (parameters.size == 1 && arguments.size == 1 && function.name?.let { it.length <= 4 || it.startsWith("set_") } == true) return
            for ((argument, name) in arguments.zip(parameters)) {
                if (name == null || name.startsWith("_") || saysName(argument.psi, name)) continue
                sink.addPresentation(InlineInlayPosition(argument.startOffset, false), hintFormat = FORMAT) { text("$name:") }
            }
        }

        private fun names(function: RtFunction): List<String?> = function.valueParameters.map { (it.pattern as? RtBindingPat)?.name }

        /** Whether the argument's own words give the parameter's name, as `width` and `self.width` do for `width`. */
        private fun saysName(argument: PsiElement, name: String): Boolean {
            var value = argument
            while (value.node.elementType === RtElementTypes.REF_EXPR || value.node.elementType === RtElementTypes.PAREN_EXPR ||
                value.node.elementType === RtElementTypes.UNARY_EXPR
            ) {
                value = firstExpression(value) ?: return false
            }
            val last = when (value.node.elementType) {
                RtElementTypes.PATH_EXPR -> PsiTreeUtil.getChildOfType(value, RtPath::class.java)?.referenceName
                RtElementTypes.FIELD_EXPR, RtElementTypes.METHOD_CALL_EXPR -> value.node.findChildByType(RtTokens.IDENTIFIER)?.text
                RtElementTypes.LAMBDA_EXPR -> return true
                else -> null
            } ?: return false
            val plain = last.lowercase().replace("_", "")
            val wanted = name.lowercase().replace("_", "")
            return plain == wanted || plain.endsWith(wanted) || plain.startsWith(wanted)
        }
    }
}

/** The type after each line of a chain of calls that runs over several lines. */
class RattleChainHintsProvider : InlayHintsProvider {
    override fun createCollector(file: PsiFile, editor: Editor): InlayHintsCollector? = if (file is RtFile) Collector else null

    private object Collector : SharedBypassCollector {
        private val LINKS = setOf(
            RtElementTypes.METHOD_CALL_EXPR, RtElementTypes.FIELD_EXPR, RtElementTypes.TRY_EXPR, RtElementTypes.AWAIT_EXPR,
        )

        private val STARTS = setOf(RtElementTypes.CALL_EXPR, RtElementTypes.PATH_EXPR, RtElementTypes.INDEX_EXPR)

        override fun collectFromElement(element: PsiElement, sink: InlayTreeSink) {
            if (!endsLine(element)) return
            // A chain of two lines shows nothing: there, the code is as short as the hint.
            var top = element
            while (top.parent?.node?.elementType in LINKS && firstExpression(top.parent) === top) top = top.parent
            var breaks = 0
            var link: PsiElement? = top
            while (link != null && link.node.elementType in LINKS) {
                link = firstExpression(link)
                if (link != null && endsLine(link)) breaks++
            }
            if (breaks < 2) return
            val type = shown(RtTyping.typeOf(element)) ?: return
            sink.addPresentation(InlineInlayPosition(element.textRange.endOffset, true), hintFormat = HintFormat.default) { text(type) }
        }

        /** Whether [element] is what a `.` on the next line is applied to. */
        private fun endsLine(element: PsiElement): Boolean {
            val parent = element.parent ?: return false
            if (parent.node?.elementType !in LINKS || firstExpression(parent) !== element) return false
            val type = element.node?.elementType ?: return false
            if (type !in LINKS && type !in STARTS) return false
            val next = element.nextSibling
            return next is PsiWhiteSpace && next.textContains('\n')
        }
    }
}
