package ai.dev.tools.rattle.antt.lexer

import ai.dev.tools.rattle.testutil.Corpus
import ai.dev.tools.rattle.testutil.lexemes
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Reads the `.antt` files of Rattle's own repository. */
class AnttLexerCorpusTest {
    @Test
    fun `no file has an unknown token`() {
        assumeTrue("no corpus", Corpus.anttFiles.isNotEmpty())
        val wrong = ArrayList<String>()
        var tokens = 0L
        var files = 0
        for (file in Corpus.anttFiles) {
            // The translation of Mathlib is a gigabyte of generated terms: a sample of it is enough.
            if ("/mathlib/" in file.path && files++ % 50 != 0) continue
            if (file.length() > 4_000_000) continue
            val text = file.readText()
            val lexemes = AnttLexer().lexemes(text)
            tokens += lexemes.size
            lexemes.firstOrNull { it.type === AnttTokens.BAD_CHARACTER }?.let {
                val line = text.substring(0, it.start).count { c -> c == '\n' } + 1
                wrong += "${Corpus.relative(file)}:$line: '${it.text}'"
            }
        }
        println("lexed $tokens antt tokens")
        assertEquals("files with an unknown token", "", wrong.take(40).joinToString("\n"))
    }
}
