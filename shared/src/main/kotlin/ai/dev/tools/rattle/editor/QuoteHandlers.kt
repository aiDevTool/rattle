package ai.dev.tools.rattle.editor

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.lexer.RtTokens
import com.intellij.codeInsight.editorActions.SimpleTokenSetQuoteHandler

/** A typed `"` gets its pair. A `'` doesn't, since it starts a lifetime more often than a character. */
class RattleQuoteHandler : SimpleTokenSetQuoteHandler(RtTokens.STRING_LITERAL, RtTokens.BYTE_STRING_LITERAL, RtTokens.C_STRING_LITERAL)

class AnttQuoteHandler : SimpleTokenSetQuoteHandler(AnttTokens.TEXT)
