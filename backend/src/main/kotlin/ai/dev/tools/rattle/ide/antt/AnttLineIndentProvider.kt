package ai.dev.tools.rattle.ide.antt

import ai.dev.tools.rattle.lang.AnttLanguage
import ai.dev.tools.rattle.antt.editor.AnttIndents
import com.intellij.lang.Language
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.codeStyle.lineIndent.LineIndentProvider

/** Enter in AnTT: the new line begins where the line above asks it to. See [AnttIndents]. */
class AnttLineIndentProvider : LineIndentProvider {
    override fun isSuitableFor(language: Language?): Boolean = language != null && language.isKindOf(AnttLanguage)

    override fun getLineIndent(project: Project, editor: Editor, language: Language?, offset: Int): String? {
        val document = editor.document
        val text = document.charsSequence
        if (offset <= 0 || offset > text.length) return null
        // From the line that Enter has just ended.
        val column = AnttIndents.below(document.getLineNumber(offset) - 1) { line ->
            text.subSequence(document.getLineStartOffset(line), document.getLineEndOffset(line))
        }
        return " ".repeat(column)
    }
}
