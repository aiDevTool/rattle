package ai.dev.tools.rattle.antt.lexer

import ai.dev.tools.rattle.testutil.dump
import ai.dev.tools.rattle.testutil.lexemes
import com.google.gson.JsonParser
import com.intellij.psi.tree.IElementType
import org.junit.Assert.assertEquals
import org.junit.Test

class AnttLexerTest {
    private fun tokens(text: String): String =
        AnttLexer().dump(text) { it === AnttTokens.WHITE_SPACE }.replace("Antt:", "")

    private fun check(text: String, expected: String) = assertEquals(expected.trimIndent(), tokens(text))

    private fun kindOf(type: IElementType): String? = when {
        type === AnttTokens.LINE_COMMENT -> "comment"
        type === AnttTokens.TEXT -> "text"
        AnttTokens.NUMERALS.contains(type) -> "numeral"
        AnttTokens.KEYWORD_SET.contains(type) -> "keyword"
        AnttTokens.SORT_SET.contains(type) -> "sort"
        AnttTokens.SIGN_SET.contains(type) -> "sign"
        AnttTokens.HOLES.contains(type) -> "hole"
        else -> null
    }

    /** `words.json` has texts with the reading of AnTT's own lexer. */
    @Test
    fun `the samples of antt's lexer`() {
        val json = javaClass.getResourceAsStream("/antt/words.json")!!.reader().use { JsonParser.parseReader(it) }
        val wrong = ArrayList<String>()
        for (sample in json.asJsonObject["samples"].asJsonArray) {
            val text = sample.asJsonArray[0].asString
            val expected = sample.asJsonArray[1].asJsonArray.map { it.asJsonArray[0].asString to it.asJsonArray[1].asString }
            val found = AnttLexer().lexemes(text).mapNotNull { lexeme -> kindOf(lexeme.type)?.let { it to lexeme.text } }
            if (found != expected) wrong += "$text\n  expected $expected\n  found    $found"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `the words that the lexer reserves`() {
        val json = javaClass.getResourceAsStream("/antt/words.json")!!.reader().use { JsonParser.parseReader(it) }.asJsonObject
        fun list(key: String) = json[key].asJsonArray.map { it.asString }
        assertEquals(list("keywords").toSet(), AnttTokens.KEYWORDS.keys)
        assertEquals(list("sorts").toSet(), AnttTokens.SORTS.keys)
        assertEquals(list("signs").toSet(), AnttTokens.SIGNS.keys + "..")
        assertEquals(list("marks"), AnttTokens.MARKS)
        assertEquals(json["delimiters"].asString, AnttTokens.DELIMITERS)
    }

    @Test
    fun `a definition`() = check(
        "abbrev pub larger : ℕ → ℕ → ℕ\nlarger x y = cond (ltb x y) y x",
        """
        abbrev 'abbrev'
        pub 'pub'
        NAME 'larger'
        : ':'
        NAME 'ℕ'
        → '→'
        NAME 'ℕ'
        → '→'
        NAME 'ℕ'
        NAME 'larger'
        NAME 'x'
        NAME 'y'
        = '='
        NAME 'cond'
        ( '('
        NAME 'ltb'
        NAME 'x'
        NAME 'y'
        ) ')'
        NAME 'y'
        NAME 'x'
        """,
    )

    @Test
    fun `imports`() = check(
        "from RattleGenerated.Prelude use List, ◌≡◌, limit as bound\nuse Rattle.core.specs.Text.Utf8 as utf8",
        """
        from 'from'
        NAME 'RattleGenerated'
        . '.'
        NAME 'Prelude'
        use 'use'
        NAME 'List'
        , ','
        NAME '◌≡◌'
        , ','
        NAME 'limit'
        as 'as'
        NAME 'bound'
        use 'use'
        NAME 'Rattle'
        . '.'
        NAME 'core'
        . '.'
        NAME 'specs'
        . '.'
        NAME 'Text'
        . '.'
        NAME 'Utf8'
        as 'as'
        NAME 'utf8'
        """,
    )

    @Test
    fun `a proof`() = check(
        "mod proofs ⦃this_target : ThisTarget⦄ where\nmax = record { returns = λ known. elim known.if-x-y.branch [ inl way ↦ grind_qf | inr way ↦ ? ] }",
        """
        mod 'mod'
        NAME 'proofs'
        ⦃ '⦃'
        NAME 'this_target'
        : ':'
        NAME 'ThisTarget'
        ⦄ '⦄'
        where 'where'
        NAME 'max'
        = '='
        record 'record'
        { '{'
        NAME 'returns'
        = '='
        λ 'λ'
        NAME 'known'
        . '.'
        elim 'elim'
        NAME 'known'
        . '.'
        NAME 'if-x-y'
        . '.'
        NAME 'branch'
        [ '['
        NAME 'inl'
        NAME 'way'
        ↦ '↦'
        NAME 'grind_qf'
        | '|'
        NAME 'inr'
        NAME 'way'
        ↦ '↦'
        HOLE '?'
        ] ']'
        } '}'
        """,
    )

    @Test
    fun `comments nest`() = check(
        "a {- b {- c -} d -} e -- f\n{- open",
        """
        NAME 'a'
        BLOCK_COMMENT '{- b {- c -} d -}'
        NAME 'e'
        LINE_COMMENT '-- f'
        BLOCK_COMMENT '{- open'
        """,
    )

    @Test
    fun `escaped names`() = check(
        "«data» ◌«in»◌ «a»b « » x.«open»",
        """
        NAME '«data»'
        NAME '◌«in»◌'
        NAME '«a»'
        NAME 'b'
        BAD_CHARACTER '«'
        BAD_CHARACTER '»'
        NAME 'x'
        . '.'
        NAME '«open»'
        """,
    )

    @Test
    fun `a text ends with its line`() = check(
        "\"a\\\"b\" \"open\nx",
        """
        TEXT '"a\"b"'
        TEXT '"open'
        NAME 'x'
        """,
    )

    @Test
    fun `the lexer starts again at any token`() {
        val text = "from M use a\ninstance pub f {ℓ} : T\nf = let instance x = y in x.0 -- c\n  pattern abbrev g : «in» → b'a'\n{! a !}"
        val whole = AnttLexer().lexemes(text)
        for ((index, lexeme) in whole.withIndex()) {
            val rest = AnttLexer().lexemes(text, lexeme.start, lexeme.state)
            assertEquals("from the token $lexeme", whole.drop(index).map { it.type to it.text }, rest.map { it.type to it.text })
        }
    }
}
