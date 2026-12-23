package ai.dev.tools.rattle.frontend

import ai.dev.tools.rattle.antt.editor.AnttSymbolInput
import ai.dev.tools.rattle.antt.editor.AnttSymbols
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile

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
