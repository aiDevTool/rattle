package ai.dev.tools.rattle.ide.hints

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.resolve.RtInference
import ai.dev.tools.rattle.resolve.RtPathResolver
import ai.dev.tools.rattle.resolve.RtResolveContext
import com.intellij.lang.parameterInfo.CreateParameterInfoContext
import com.intellij.lang.parameterInfo.ParameterInfoHandler
import com.intellij.lang.parameterInfo.ParameterInfoUIContext
import com.intellij.lang.parameterInfo.ParameterInfoUtils
import com.intellij.lang.parameterInfo.UpdateParameterInfoContext
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil

/** What a call expects: the parameters of a function or a method, or the fields of a tuple struct or variant. */
class RattleParameters(val parameters: List<String>) {
    val text: String get() = if (parameters.isEmpty()) NONE else parameters.joinToString(", ")

    /** Where the parameter of an index is in [text]. */
    fun range(index: Int): TextRange {
        if (index !in parameters.indices) return TextRange.EMPTY_RANGE
        val start = parameters.take(index).sumOf { it.length + 2 }
        return TextRange(start, start + parameters[index].length)
    }

    companion object {
        val NONE: String get() = RattleBundle.message("parameter.info.handler.no.parameters")

        private val SPACES = Regex("\\s+")

        private fun oneLine(element: PsiElement): String = element.text.trim().replace(SPACES, " ")

        /** [withSelf] is for `Point::len(&p)`, where the receiver is written as an argument. */
        fun of(function: RtFunction, withSelf: Boolean): RattleParameters {
            val own = function.valueParameters.map(::oneLine)
            val self = function.selfParameter?.takeIf { withSelf }?.let(::oneLine)
            return RattleParameters(listOfNotNull(self) + own)
        }

        private fun tupleFields(holder: PsiElement): RattleParameters? {
            val fields = holder.node.findChildByType(RtElementTypes.TUPLE_FIELDS) ?: return null
            return RattleParameters(fields.getChildren(null).filter { it.elementType === RtElementTypes.TUPLE_FIELD }.map { oneLine(it.psi) })
        }

        /** What the call of an argument list expects, or nothing when the callee is unknown. */
        fun ofCall(arguments: PsiElement): List<RattleParameters> {
            val call = arguments.parent ?: return emptyList()
            val context = RtResolveContext()
            return when (call.node.elementType) {
                RtElementTypes.METHOD_CALL_EXPR ->
                    RtInference.method(call, context).filterIsInstance<RtFunction>().map { of(it, withSelf = false) }
                RtElementTypes.CALL_EXPR -> {
                    val callee = call.node.getChildren(RtElementTypes.EXPRESSIONS).firstOrNull()?.psi ?: return emptyList()
                    if (callee.node.elementType !== RtElementTypes.PATH_EXPR) return emptyList()
                    val path = PsiTreeUtil.getChildOfType(callee, RtPath::class.java) ?: return emptyList()
                    RtPathResolver.resolve(path, context).mapNotNull { target ->
                        when (target) {
                            is RtFunction -> of(target, withSelf = true)
                            is RtStructItem, is RtEnumVariant -> tupleFields(target)
                            else -> null
                        }
                    }
                }
                else -> emptyList()
            }
        }
    }
}

class RattleParameterInfoHandler : ParameterInfoHandler<PsiElement, RattleParameters> {
    override fun findElementForParameterInfo(context: CreateParameterInfoContext): PsiElement? {
        val arguments = argumentsAt(context.file, context.offset) ?: return null
        val found = RattleParameters.ofCall(arguments)
        if (found.isEmpty()) return null
        context.itemsToShow = found.toTypedArray()
        return arguments
    }

    override fun showParameterInfo(element: PsiElement, context: CreateParameterInfoContext) {
        context.showHint(element, element.textRange.startOffset, this)
    }

    override fun findElementForUpdatingParameterInfo(context: UpdateParameterInfoContext): PsiElement? =
        argumentsAt(context.file, context.offset)

    override fun updateParameterInfo(owner: PsiElement, context: UpdateParameterInfoContext) {
        if (context.parameterOwner != null && context.parameterOwner !== owner) {
            context.removeHint()
            return
        }
        context.setCurrentParameter(ParameterInfoUtils.getCurrentParameterIndex(owner.node, context.offset, RtTokens.COMMA))
    }

    override fun updateUI(parameters: RattleParameters, context: ParameterInfoUIContext) {
        val range = parameters.range(context.currentParameterIndex)
        context.setupUIComponentPresentation(
            parameters.text, range.startOffset, range.endOffset, !context.isUIComponentEnabled, false, false, context.defaultParameterColor,
        )
    }

    companion object {
        /** The innermost argument list around an offset: after its `(` and not after its `)`. */
        fun argumentsAt(file: PsiFile, offset: Int): PsiElement? {
            val at = file.findElementAt(offset) ?: file.findElementAt(offset - 1) ?: return null
            // The spaces after an unclosed list are outside of it, so the search also starts before them.
            val before = if (at is PsiWhiteSpace || at is PsiErrorElement) PsiTreeUtil.prevVisibleLeaf(at) else null
            return listOfNotNull(at, before).firstNotNullOfOrNull { climb(it, offset) }
        }

        private fun climb(start: PsiElement, offset: Int): PsiElement? {
            var element: PsiElement? = start
            while (element != null && element !is PsiFile) {
                if (element.node.elementType === RtElementTypes.VALUE_ARGUMENT_LIST) {
                    val range = element.textRange
                    val closed = element.node.lastChildNode?.elementType === RtTokens.RPAREN
                    if (offset > range.startOffset && (offset < range.endOffset || !closed)) return element
                }
                element = element.parent
            }
            return null
        }
    }
}
