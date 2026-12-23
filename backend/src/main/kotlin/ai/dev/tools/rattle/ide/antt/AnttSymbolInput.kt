package ai.dev.tools.rattle.ide.antt

import ai.dev.tools.rattle.antt.editor.AnttSymbolInput
import ai.dev.tools.rattle.antt.editor.AnttSymbols
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.PlainPrefixMatcher
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder

/** Offers the signs of AnTT by their short names after a backslash: `\to` writes `→`. */
class AnttSymbolCompletionContributor : CompletionContributor() {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        val offset = parameters.offset
        val text = parameters.editor.document.charsSequence
        val start = AnttSymbols.startOfName(text, offset) ?: return
        if (!AnttSymbolInput.isAnttText(parameters.originalFile, start)) return
        val typed = text.subSequence(start, offset).toString()
        val matching = result.withPrefixMatcher(PlainPrefixMatcher(typed, true))
        AnttSymbols.TABLE.forEachIndexed { index, (name, symbol) ->
            val written = AnttSymbols.ESCAPE + name
            val element = LookupElementBuilder.create(written).withTypeText(symbol).withInsertHandler { context, _ ->
                context.document.replaceString(context.startOffset, context.tailOffset, symbol)
                context.editor.caretModel.moveToOffset(context.startOffset + symbol.length)
            }
            // The name as it is typed comes first, and then the table's own order.
            val priority = if (written == typed) 1000.0 else -index.toDouble()
            matching.addElement(PrioritizedLookupElement.withPriority(element, priority))
        }
        // What follows a backslash is no name of the file.
        result.stopHere()
    }
}
