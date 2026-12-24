package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.lang.kindText
import ai.dev.tools.rattle.lexer.RattleLexer
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtNamedElementImpl
import com.intellij.lang.cacheBuilder.VersionedWordsScanner
import com.intellij.lang.cacheBuilder.WordOccurrence
import com.intellij.lang.cacheBuilder.WordsScanner
import com.intellij.lang.findUsages.FindUsagesProvider
import com.intellij.lang.refactoring.NamesValidator
import com.intellij.lang.refactoring.RefactoringSupportProvider
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.util.Processor

/**
 * The words of a Rattle file, for the index that a search for usages starts from. A raw name such as
 * `r#type` is the word `type`, and a lifetime `'a` is the word `a`. The names in a clause's AnTT text are
 * words of the code, since they may be the function's parameters.
 */
class RattleWordsScanner : VersionedWordsScanner() {
    override fun getVersion(): Int = 1

    override fun processWords(fileText: CharSequence, processor: Processor<in WordOccurrence>) {
        val lexer = RattleLexer()
        lexer.start(fileText, 0, fileText.length, 0)
        val occurrence = WordOccurrence(fileText, 0, 0, null)
        while (true) {
            val type = lexer.tokenType ?: break
            val start = lexer.tokenStart
            val end = lexer.tokenEnd
            val goesOn = when {
                type === RtTokens.IDENTIFIER -> {
                    val from = if (end - start > 2 && fileText[start] == 'r' && fileText[start + 1] == '#') start + 2 else start
                    occurrence.init(fileText, from, end, WordOccurrence.Kind.CODE)
                    processor.process(occurrence)
                }
                type === RtTokens.LIFETIME -> {
                    occurrence.init(fileText, start + 1, end, WordOccurrence.Kind.CODE)
                    processor.process(occurrence)
                }
                type === RtTokens.ANTT_CODE -> words(fileText, start, end, WordOccurrence.Kind.CODE, occurrence, processor)
                RtTokens.COMMENTS.contains(type) -> words(fileText, start, end, WordOccurrence.Kind.COMMENTS, occurrence, processor)
                RtTokens.QUOTED.contains(type) -> words(fileText, start, end, WordOccurrence.Kind.LITERALS, occurrence, processor)
                RtTokens.KEYWORD_SET.contains(type) -> {
                    // `self`, `Self`, `crate` and `super` name things too.
                    occurrence.init(fileText, start, end, WordOccurrence.Kind.CODE)
                    processor.process(occurrence)
                }
                else -> true
            }
            if (!goesOn) return
            lexer.advance()
        }
    }

    private fun words(
        text: CharSequence,
        from: Int,
        to: Int,
        kind: WordOccurrence.Kind,
        occurrence: WordOccurrence,
        processor: Processor<in WordOccurrence>,
    ): Boolean {
        var i = from
        while (i < to) {
            if (!isWordPart(text[i])) {
                i++
                continue
            }
            val start = i
            while (i < to && isWordPart(text[i])) i++
            occurrence.init(text, start, i, kind)
            if (!processor.process(occurrence)) return false
        }
        return true
    }

    private fun isWordPart(c: Char): Boolean = c == '_' || c.isLetterOrDigit()
}

class RattleFindUsagesProvider : FindUsagesProvider {
    override fun getWordsScanner(): WordsScanner = RattleWordsScanner()

    override fun canFindUsagesFor(element: PsiElement): Boolean = element is RtNamedElement

    override fun getHelpId(element: PsiElement): String? = null

    override fun getType(element: PsiElement): String = (element as? RtNamedElement)?.kindText.orEmpty()

    override fun getDescriptiveName(element: PsiElement): String = (element as? RtNamedElement)?.name.orEmpty()

    override fun getNodeText(element: PsiElement, useFullName: Boolean): String =
        (element as? RtNamedElementImpl)?.presentableText ?: (element as? RtNamedElement)?.name.orEmpty()
}

class RattleNamesValidator : NamesValidator {
    /** A keyword that can't be a name even as a raw one, or a word that the language keeps for later. */
    override fun isKeyword(name: String, project: Project?): Boolean = name in RtTokens.NEVER_RAW || name in RtTokens.RESERVED_WORDS

    /** A name, a lifetime such as `'a`, or a keyword that a raw name can spell. */
    override fun isIdentifier(name: String, project: Project?): Boolean {
        if (name.isEmpty()) return false
        val lexer = RattleLexer()
        lexer.start(name, 0, name.length, 0)
        val type = lexer.tokenType
        if (lexer.tokenEnd != name.length) return false
        return type === RtTokens.IDENTIFIER || type === RtTokens.LIFETIME ||
            (name in RtTokens.KEYWORDS && name !in RtTokens.NEVER_RAW) || name in RtTokens.CLAUSE_WORDS
    }
}

/** What every side of the IDE knows of refactoring Rattle. The backend's own provider adds its handlers to it. */
open class RattleSharedRefactoringSupport : RefactoringSupportProvider() {
    /**
     * Renaming goes through the references, and not through the text alone: the `x` of `Point { x }` is a
     * field and a variable at once, and renaming one of them has to keep the other.
     */
    override fun isMemberInplaceRenameAvailable(element: PsiElement, context: PsiElement?): Boolean = element is RtNamedElement
}
