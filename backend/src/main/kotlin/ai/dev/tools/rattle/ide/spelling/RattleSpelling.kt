package ai.dev.tools.rattle.ide.spelling

import ai.dev.tools.rattle.lexer.RtTokens
import com.intellij.psi.PsiElement
import com.intellij.spellchecker.tokenizer.SpellcheckingStrategy
import com.intellij.spellchecker.tokenizer.Tokenizer

/** Spelling is checked in comments, in the names that the code declares, and in quoted text. */
class RattleSpellcheckingStrategy : SpellcheckingStrategy() {
    override fun getTokenizer(element: PsiElement): Tokenizer<*> =
        if (element.node?.elementType in RtTokens.STRING_LITERALS) TEXT_TOKENIZER else super.getTokenizer(element)
}

/** In AnTT: comments and declared names. */
class AnttSpellcheckingStrategy : SpellcheckingStrategy()
