package ai.dev.tools.rattle.antt.resolve

import ai.dev.tools.rattle.lang.kindText
import ai.dev.tools.rattle.lang.RattleKinds
import ai.dev.tools.rattle.psi.RtLabelDecl
import ai.dev.tools.rattle.antt.lexer.AnttLexer
import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.project.AnttProjects
import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttNameRef
import ai.dev.tools.rattle.lang.AnttFileType
import com.intellij.lang.cacheBuilder.VersionedWordsScanner
import com.intellij.lang.cacheBuilder.WordOccurrence
import com.intellij.lang.cacheBuilder.WordsScanner
import com.intellij.lang.findUsages.FindUsagesProvider
import com.intellij.lang.refactoring.NamesValidator
import com.intellij.lang.refactoring.RefactoringSupportProvider
import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiReference
import com.intellij.psi.impl.cache.CacheManager
import com.intellij.psi.search.UsageSearchContext
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.Processor

/**
 * The words of an AnTT file, for the index that a search for usages starts from. A name such as `zero-add`
 * or `mem-filter'` is more than the platform takes for a word, so it is a word here as a whole, without the
 * marks of an escape, and so is each run of letters and digits in it, which is what the platform asks for.
 */
class AnttWordsScanner : VersionedWordsScanner() {
    override fun getVersion(): Int = 1

    override fun processWords(fileText: CharSequence, processor: Processor<in WordOccurrence>) {
        val lexer = AnttLexer()
        lexer.start(fileText, 0, fileText.length, 0)
        val occurrence = WordOccurrence(fileText, 0, 0, null)
        while (true) {
            val type = lexer.tokenType ?: break
            val start = lexer.tokenStart
            val end = lexer.tokenEnd
            val goesOn = when {
                type === AnttTokens.NAME -> {
                    var from = start
                    var to = end
                    if (to - from > 2 && fileText[from] == '«' && fileText[to - 1] == '»') {
                        from++
                        to--
                    }
                    occurrence.init(fileText, from, to, WordOccurrence.Kind.CODE)
                    processor.process(occurrence) && runs(fileText, start, end, WordOccurrence.Kind.CODE, occurrence, processor, from, to)
                }
                type in AnttTokens.COMMENTS -> runs(fileText, start, end, WordOccurrence.Kind.COMMENTS, occurrence, processor, -1, -1)
                type === AnttTokens.TEXT -> runs(fileText, start, end, WordOccurrence.Kind.LITERALS, occurrence, processor, -1, -1)
                else -> true
            }
            if (!goesOn) return
            lexer.advance()
        }
    }

    /** The runs of letters and digits between two places, but for the one that was given as a whole. */
    private fun runs(
        text: CharSequence,
        from: Int,
        to: Int,
        kind: WordOccurrence.Kind,
        occurrence: WordOccurrence,
        processor: Processor<in WordOccurrence>,
        givenFrom: Int,
        givenTo: Int,
    ): Boolean {
        var i = from
        while (i < to) {
            if (!Character.isJavaIdentifierPart(text[i])) {
                i++
                continue
            }
            val start = i
            while (i < to && Character.isJavaIdentifierPart(text[i])) i++
            if (start == givenFrom && i == givenTo) continue
            occurrence.init(text, start, i, kind)
            if (!processor.process(occurrence)) return false
        }
        return true
    }
}

class AnttFindUsagesProvider : FindUsagesProvider {
    override fun getWordsScanner(): WordsScanner = AnttWordsScanner()

    override fun canFindUsagesFor(element: PsiElement): Boolean = element is AnttDefinedName || element is AnttFile

    override fun getHelpId(element: PsiElement): String? = null

    override fun getType(element: PsiElement): String = when (element) {
        is AnttDefinedName -> element.kindText
        is AnttFile -> RattleKinds.shown("module")
        else -> ""
    }

    override fun getDescriptiveName(element: PsiElement): String = when (element) {
        is AnttDefinedName -> element.name
        is AnttFile -> AnttModules.simpleName(element) ?: element.name
        else -> ""
    }

    override fun getNodeText(element: PsiElement, useFullName: Boolean): String = getDescriptiveName(element)
}

object AnttModules {
    /** The file of the module that a `mod B` line declares. */
    fun fileOf(line: AnttDefinedName): AnttFile? {
        if (!line.isModuleLine) return null
        val virtual = AnttProjects.virtualFile(line) ?: return null
        return AnttProjects.psi(line.project, AnttProjects.child(virtual, line.name))
    }

    /** The `mod B` line that makes a file the module `B`: in the file of the module above it. */
    fun lineOf(file: AnttFile): AnttDefinedName? {
        val virtual = AnttProjects.virtualFile(file) ?: return null
        val isFolderModule = virtual.name == AnttProjects.ROOT_FILE
        val name = if (isFolderModule) virtual.parent?.name else virtual.nameWithoutExtension
        val folder = (if (isFolderModule) virtual.parent?.parent else virtual.parent) ?: return null
        val parent = folder.findChild(AnttProjects.ROOT_FILE)?.takeIf { it != virtual }
            ?: folder.parent?.findChild(folder.name + ".antt")
        val psi = AnttProjects.psi(file.project, parent) ?: return null
        return PsiTreeUtil.findChildrenOfType(psi, AnttDefinedName::class.java)
            .firstOrNull { it.isModuleLine && it.name == name && it.parent.parent === psi }
    }

    /** The last name of a file's module: `Vec` for `Data/Vec.antt` and for `Data/Vec/Lib.antt`, the library's for its root. */
    fun simpleName(file: AnttFile): String? {
        val virtual = AnttProjects.virtualFile(file) ?: return null
        return AnttProjects.moduleName(virtual)?.substringAfterLast('.') ?: virtual.nameWithoutExtension
    }
}

class AnttNamesValidator : NamesValidator {
    /** A reserved word can be a name too: it is then written between `«` and `»`. */
    override fun isKeyword(name: String, project: Project?): Boolean = false

    override fun isIdentifier(name: String, project: Project?): Boolean {
        if (name.isEmpty()) return false
        val spelled = AnttNames.spell(name)
        val lexer = AnttLexer()
        lexer.start(spelled, 0, spelled.length, 0)
        return lexer.tokenType === AnttTokens.NAME && lexer.tokenEnd == spelled.length
    }
}

class AnttRefactoringSupportProvider : RefactoringSupportProvider() {
    override fun isMemberInplaceRenameAvailable(element: PsiElement, context: PsiElement?): Boolean = element is AnttDefinedName
}

/**
 * Finds the usages that a search for the declared name's text misses: an operator is written by its words,
 * `a + b` for `◌+◌`, a name of signs alone has no word of letters to ask the index for, and a module is
 * named by its file's name without `.antt`, or by its folder's.
 */
class AnttReferencesSearch : QueryExecutorBase<PsiReference, ReferencesSearch.SearchParameters>(true) {
    override fun processQuery(parameters: ReferencesSearch.SearchParameters, consumer: Processor<in PsiReference>) {
        val element = parameters.elementToSearch
        val words = when (element) {
            is AnttFile -> listOfNotNull(AnttModules.simpleName(element))
            is AnttDefinedName -> {
                val name = element.name
                val parts = AnttNames.parts(name)
                when {
                    parts.isNotEmpty() -> parts + name
                    name.none(Character::isJavaIdentifierPart) -> listOf(name)
                    else -> return
                }
            }
            // A label names its loop in the proofs without its `'`: `loop-scan` for `'scan`.
            is RtLabelDecl -> element.name?.removePrefix("'")?.let { listOf("loop-$it", "loop-$it-measure") } ?: return
            else -> return
        }
        val project = element.project
        val scope = parameters.effectiveSearchScope
        val files = LinkedHashSet<AnttFile>()
        when (scope) {
            is LocalSearchScope -> scope.scope.mapNotNullTo(files) { it.containingFile as? AnttFile }
            is GlobalSearchScope -> {
                val manager = PsiManager.getInstance(project)
                val restricted = GlobalSearchScope.getScopeRestrictedByFileTypes(scope, AnttFileType)
                for (word in words.distinct()) {
                    for (virtual in CacheManager.getInstance(project).getVirtualFilesWithWord(word, UsageSearchContext.ANY, restricted, true)) {
                        (manager.findFile(virtual) as? AnttFile)?.let(files::add)
                    }
                }
            }
        }
        val wanted = words.toSet()
        for (file in files) {
            for (ref in PsiTreeUtil.findChildrenOfType(file, AnttNameRef::class.java)) {
                if (ref.referenceName !in wanted) continue
                if (scope is LocalSearchScope && scope.scope.none { PsiTreeUtil.isAncestor(it, ref, false) }) continue
                val reference = ref.reference
                if (reference.isReferenceTo(element) && !consumer.process(reference)) return
            }
        }
    }
}
