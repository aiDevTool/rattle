package ai.dev.tools.rattle.ide.antt

import ai.dev.tools.rattle.antt.editor.AnttSymbols
import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.PlainPrefixMatcher
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile

object AnttSymbolInput {
    /**
     * Whether the text before an offset is AnTT's: anywhere in an AnTT file but inside a quoted text, and
     * in a Rattle file inside the braces of a clause.
     */
    fun isAnttText(file: PsiFile, offset: Int): Boolean {
        val at = file.findElementAt(offset)?.node?.elementType
        val before = if (offset > 0) file.findElementAt(offset - 1)?.node?.elementType else null
        return when (file) {
            is AnttFile -> at !== AnttTokens.TEXT && at !== AnttTokens.BYTE
            // The text of a clause is one token between its braces.
            is RtFile -> at === RtTokens.ANTT_CODE || before === RtTokens.ANTT_CODE
            else -> false
        }
    }
}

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

/** Opens the list of signs at a backslash, and writes the sign of a short name when a space ends it. */
class AnttSymbolTypedHandler : TypedHandlerDelegate() {
    override fun checkAutoPopup(charTyped: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (charTyped != AnttSymbols.ESCAPE || (file !is AnttFile && file !is RtFile)) return Result.CONTINUE
        if (file is AnttFile || AnttSymbolInput.isAnttText(file, editor.caretModel.offset)) {
            AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
        }
        return Result.CONTINUE
    }

    override fun charTyped(c: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (c != ' ' || (file !is AnttFile && file !is RtFile)) return Result.CONTINUE
        val document = editor.document
        val end = editor.caretModel.offset - 1
        if (end <= 0) return Result.CONTINUE
        val text = document.charsSequence
        val start = AnttSymbols.startOfName(text, end) ?: return Result.CONTINUE
        val symbol = AnttSymbols.symbol(text.subSequence(start + 1, end).toString()) ?: return Result.CONTINUE
        PsiDocumentManager.getInstance(project).commitDocument(document)
        if (!AnttSymbolInput.isAnttText(file, start)) return Result.CONTINUE
        document.replaceString(start, end, symbol)
        return Result.CONTINUE
    }
}
