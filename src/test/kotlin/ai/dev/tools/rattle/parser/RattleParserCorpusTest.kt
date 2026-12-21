package ai.dev.tools.rattle.parser

import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.ParsingTestCase

/** Parses every `.rt` file of Rattle's own repository. A file that the compiler takes has no error here. */
class RattleParserCorpusTest : ParsingTestCase("", "rt", RattleParserDefinition()) {
    override fun getTestDataPath(): String = "src/test/testData"

    fun `test no file has a syntax error`() {
        if (Corpus.rattleFiles.isEmpty()) {
            println("no corpus")
            return
        }
        val wrong = ArrayList<String>()
        var parsed = 0
        for (file in Corpus.rattleFiles) {
            // These hold what the compiler has to refuse.
            if ("/tests/errors/" in file.path) continue
            val text = file.readText()
            val psi = createPsiFile(file.nameWithoutExtension, text)
            assertEquals(text, psi.text)
            parsed++
            val error = PsiTreeUtil.findChildOfType(psi, PsiErrorElement::class.java) ?: continue
            val line = text.substring(0, error.textOffset).count { it == '\n' } + 1
            val column = error.textOffset - (text.lastIndexOf('\n', error.textOffset - 1) + 1) + 1
            wrong += "${Corpus.relative(file)}:$line:$column: ${error.errorDescription}"
        }
        println("parsed $parsed files, ${wrong.size} with an error")
        java.io.File("build/parser-corpus-errors.txt").writeText(wrong.joinToString("\n"))
        assertEquals("files with a syntax error", "", wrong.take(60).joinToString("\n"))
    }
}
