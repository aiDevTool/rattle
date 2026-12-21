package ai.dev.tools.rattle.antt.parser

import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.ParsingTestCase

class AnttParserTest : ParsingTestCase("antt/parser", "antt", AnttParserDefinition()) {
    override fun getTestDataPath(): String = "src/test/testData"

    override fun skipSpaces(): Boolean = true

    override fun includeRanges(): Boolean = false

    fun testDeclarations() {
        doTest(true)
        assertNull(PsiTreeUtil.findChildOfType(myFile, PsiErrorElement::class.java))
    }

    fun `test an unclosed bracket ends with its declaration`() {
        val file = createPsiFile("a", "f = (a b\ng : ℕ\n")
        val kinds = file.children.map { it.node.elementType.toString() }.filter { it != "WHITE_SPACE" }
        assertEquals(listOf("CLAUSE", "SIGNATURE"), kinds)
        assertNotNull(PsiTreeUtil.findChildOfType(file, PsiErrorElement::class.java))
    }

    /** Parses the `.antt` files of Rattle's own repository. A file that AnTT takes has no error here. */
    fun `test no file of the corpus has a syntax error`() {
        if (Corpus.anttFiles.isEmpty()) {
            println("no corpus")
            return
        }
        val wrong = ArrayList<String>()
        var parsed = 0
        var index = 0
        for (file in Corpus.anttFiles) {
            // The translation of Mathlib is a gigabyte of generated terms: a sample of it is enough.
            if ("/mathlib/" in file.path && index++ % 50 != 0) continue
            if (file.length() > 1_000_000) continue
            // These hold what AnTT has to refuse, or its core format, which is another language.
            if ("/reject/" in file.path || "/fixtures/" in file.path || file.name.endsWith(".core.antt")) continue
            val text = file.readText()
            val psi = createPsiFile(file.nameWithoutExtension, text)
            parsed++
            val error = PsiTreeUtil.findChildOfType(psi, PsiErrorElement::class.java) ?: continue
            val line = text.substring(0, error.textOffset).count { it == '\n' } + 1
            wrong += "${Corpus.relative(file)}:$line: ${error.errorDescription}"
        }
        println("parsed $parsed antt files, ${wrong.size} with an error")
        java.io.File("build/antt-corpus-errors.txt").writeText(wrong.joinToString("\n"))
        assertEquals("files with a syntax error", "", wrong.take(40).joinToString("\n"))
    }
}
