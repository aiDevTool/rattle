package ai.dev.tools.rattle.lexer

import ai.dev.tools.rattle.testutil.Corpus
import ai.dev.tools.rattle.testutil.lexemes
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Reads every `.rt` file of Rattle's own repository. */
class RattleLexerCorpusTest {
    @Test
    fun `no file has an unknown token`() {
        assumeTrue("no corpus", Corpus.rattleFiles.isNotEmpty())
        val wrong = ArrayList<String>()
        var tokens = 0
        for (file in Corpus.rattleFiles) {
            val text = file.readText()
            val lexemes = RattleLexer().lexemes(text)
            tokens += lexemes.size
            assertEquals(Corpus.relative(file), text, lexemes.joinToString("") { it.text })
            // The tests of the compiler's errors hold what no file should.
            if ("/tests/errors/" in file.path) continue
            lexemes.firstOrNull { it.type === RtTokens.BAD_CHARACTER }?.let {
                val line = text.substring(0, it.start).count { c -> c == '\n' } + 1
                wrong += "${Corpus.relative(file)}:$line: '${it.text}'"
            }
        }
        println("lexed ${Corpus.rattleFiles.size} files, $tokens tokens")
        assertEquals("files with an unknown token", "", wrong.take(40).joinToString("\n"))
    }

    @Test
    fun `the lexer starts again at any token`() {
        assumeTrue("no corpus", Corpus.rattleFiles.isNotEmpty())
        val files = Corpus.rattleFiles.filterIndexed { index, _ -> index % 40 == 0 }
        for (file in files) {
            val text = file.readText()
            val whole = RattleLexer().lexemes(text)
            for (index in whole.indices step 53) {
                val lexeme = whole[index]
                val rest = RattleLexer().lexemes(text, lexeme.start, lexeme.state)
                assertEquals("${Corpus.relative(file)} from the token $lexeme", whole.size - index, rest.size)
                assertEquals(whole.subList(index, minOf(whole.size, index + 30)), rest.take(30))
            }
        }
    }
}
