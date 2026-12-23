package ai.dev.tools.rattle.antt.editor

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.psi.PsiFile

/** Where the signs of AnTT are typed by their short names: asked by the list of signs and by the typing of one. */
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
