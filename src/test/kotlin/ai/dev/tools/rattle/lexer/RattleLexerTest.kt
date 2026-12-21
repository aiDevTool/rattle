package ai.dev.tools.rattle.lexer

import ai.dev.tools.rattle.testutil.dump
import ai.dev.tools.rattle.testutil.lexemes
import org.junit.Assert.assertEquals
import org.junit.Test

class RattleLexerTest {
    private fun tokens(text: String): String =
        RattleLexer().dump(text) { it === RtTokens.WHITE_SPACE }.replace("Rt:", "")

    private fun check(text: String, expected: String) = assertEquals(expected.trimIndent(), tokens(text))

    @Test
    fun `keywords and names`() = check(
        "fn main_1 Self self _ _x crate gen",
        """
        fn 'fn'
        IDENTIFIER 'main_1'
        Self 'Self'
        self 'self'
        _ '_'
        IDENTIFIER '_x'
        crate 'crate'
        RESERVED_KEYWORD 'gen'
        """,
    )

    @Test
    fun `the longest punctuation wins`() = check(
        "..= <= == != || :: -> => .. += & | ^ ! ? # @ $",
        """
        ..= '..='
        <= '<='
        == '=='
        != '!='
        || '||'
        :: '::'
        -> '->'
        => '=>'
        .. '..'
        += '+='
        & '&'
        | '|'
        ^ '^'
        ! '!'
        ? '?'
        # '#'
        @ '@'
        $ '$'
        """,
    )

    @Test
    fun `the parser joins what may end a list of generic arguments`() = check(
        "<<= >>= << >> >= &&",
        """
        < '<'
        <= '<='
        > '>'
        > '>'
        = '='
        < '<'
        < '<'
        > '>'
        > '>'
        > '>'
        = '='
        & '&'
        & '&'
        """,
    )

    @Test
    fun numbers() = check(
        "0 1_000 0xff_u8 0o17 0b1010 1.5 1. 1e3 1e-3 2.5E+10f64 1f32 1u8 1..2 1.max(2) 0xdead_beef 1_f64 9e",
        """
        INTEGER_LITERAL '0'
        INTEGER_LITERAL '1_000'
        INTEGER_LITERAL '0xff_u8'
        INTEGER_LITERAL '0o17'
        INTEGER_LITERAL '0b1010'
        FLOAT_LITERAL '1.5'
        FLOAT_LITERAL '1.'
        FLOAT_LITERAL '1e3'
        FLOAT_LITERAL '1e-3'
        FLOAT_LITERAL '2.5E+10f64'
        FLOAT_LITERAL '1f32'
        INTEGER_LITERAL '1u8'
        INTEGER_LITERAL '1'
        .. '..'
        INTEGER_LITERAL '2'
        INTEGER_LITERAL '1'
        . '.'
        IDENTIFIER 'max'
        ( '('
        INTEGER_LITERAL '2'
        ) ')'
        INTEGER_LITERAL '0xdead_beef'
        FLOAT_LITERAL '1_f64'
        INTEGER_LITERAL '9e'
        """,
    )

    @Test
    fun `a tuple's field is a number after a dot`() = check(
        "t.0.1 0..1.5",
        """
        IDENTIFIER 't'
        . '.'
        INTEGER_LITERAL '0'
        . '.'
        INTEGER_LITERAL '1'
        INTEGER_LITERAL '0'
        .. '..'
        FLOAT_LITERAL '1.5'
        """,
    )

    @Test
    fun `strings and characters`() = check(
        """"a\"b" 'c' '\'' '\n' '\u{1F600}' 'λ' b'x' b'\\' b"bytes" c"text" """,
        """
        STRING_LITERAL '"a\"b"'
        CHAR_LITERAL ''c''
        CHAR_LITERAL ''\'''
        CHAR_LITERAL ''\n''
        CHAR_LITERAL ''\u{1F600}''
        CHAR_LITERAL ''λ''
        BYTE_LITERAL 'b'x''
        BYTE_LITERAL 'b'\\''
        BYTE_STRING_LITERAL 'b"bytes"'
        C_STRING_LITERAL 'c"text"'
        """,
    )

    @Test
    fun `a string may span lines`() = check(
        "\"one\ntwo\" x",
        """
        STRING_LITERAL '"one\ntwo"'
        IDENTIFIER 'x'
        """,
    )

    @Test
    fun `a string that is never closed ends with its line`() = check(
        "let s = \"abc\nlet",
        """
        let 'let'
        IDENTIFIER 's'
        = '='
        STRING_LITERAL '"abc'
        let 'let'
        """,
    )

    @Test
    fun `raw strings`() = check(
        """r"\" r#"a"b"# br##"x"#y"## cr"z" r#"open"x""",
        """
        RAW_STRING_LITERAL 'r"\"'
        RAW_STRING_LITERAL 'r#"a"b"#'
        RAW_BYTE_STRING_LITERAL 'br##"x"#y"##'
        RAW_C_STRING_LITERAL 'cr"z"'
        RAW_STRING_LITERAL 'r#"open"x'
        """,
    )

    @Test
    fun `lifetimes and labels`() = check(
        "&'a T 'static 'outer: loop b'a 'x'",
        """
        & '&'
        LIFETIME ''a'
        IDENTIFIER 'T'
        LIFETIME ''static'
        LIFETIME ''outer'
        : ':'
        loop 'loop'
        IDENTIFIER 'b'
        LIFETIME ''a'
        CHAR_LITERAL ''x''
        """,
    )

    @Test
    fun `only a keyword has a raw name`() = check(
        "r#type r#match r#crate r#name",
        """
        IDENTIFIER 'r#type'
        IDENTIFIER 'r#match'
        IDENTIFIER 'r'
        # '#'
        crate 'crate'
        IDENTIFIER 'r'
        # '#'
        IDENTIFIER 'name'
        """,
    )

    @Test
    fun comments() = check(
        "// a\n/// b\n//! c\n//// d\n/* e */ /** f */ /*! g */ /**/ /*** h */ /* i /* j */ k */ x /* open",
        """
        LINE_COMMENT '// a'
        OUTER_LINE_DOC '/// b'
        INNER_LINE_DOC '//! c'
        LINE_COMMENT '//// d'
        BLOCK_COMMENT '/* e */'
        OUTER_BLOCK_DOC '/** f */'
        INNER_BLOCK_DOC '/*! g */'
        BLOCK_COMMENT '/**/'
        BLOCK_COMMENT '/*** h */'
        BLOCK_COMMENT '/* i /* j */ k */'
        IDENTIFIER 'x'
        BLOCK_COMMENT '/* open'
        """,
    )

    @Test
    fun `characters outside ASCII are one unknown token`() = check(
        "a λ≡ b ` \\",
        """
        IDENTIFIER 'a'
        BAD_CHARACTER 'λ≡'
        IDENTIFIER 'b'
        BAD_CHARACTER '`'
        BAD_CHARACTER '\'
        """,
    )

    @Test
    fun `a clause holds antt text`() = check(
        "fn max(x: u8) -> u8\n    ensures { result ≡ specs.larger x y }\n{ x }",
        """
        fn 'fn'
        IDENTIFIER 'max'
        ( '('
        IDENTIFIER 'x'
        : ':'
        IDENTIFIER 'u8'
        ) ')'
        -> '->'
        IDENTIFIER 'u8'
        ensures 'ensures'
        { '{'
        ANTT_CODE ' result ≡ specs.larger x y '
        } '}'
        { '{'
        IDENTIFIER 'x'
        } '}'
        """,
    )

    @Test
    fun `each form of a clause`() = check(
        """
        fn f()
            requires* { a }
            ensures sum { b }
            requires io { c }
            ghost limit: { ℕ }
            total_if { d }
            panics_only_if { e }
            canceled { f }
            always io { g }
            spec { h }
            for "x86_64-linux" { i }
        {}
        """.trimIndent(),
        """
        fn 'fn'
        IDENTIFIER 'f'
        ( '('
        ) ')'
        requires 'requires'
        * '*'
        { '{'
        ANTT_CODE ' a '
        } '}'
        ensures 'ensures'
        IDENTIFIER 'sum'
        { '{'
        ANTT_CODE ' b '
        } '}'
        requires 'requires'
        IDENTIFIER 'io'
        { '{'
        ANTT_CODE ' c '
        } '}'
        ghost 'ghost'
        IDENTIFIER 'limit'
        : ':'
        { '{'
        ANTT_CODE ' ℕ '
        } '}'
        total_if 'total_if'
        { '{'
        ANTT_CODE ' d '
        } '}'
        panics_only_if 'panics_only_if'
        { '{'
        ANTT_CODE ' e '
        } '}'
        canceled 'canceled'
        { '{'
        ANTT_CODE ' f '
        } '}'
        always 'always'
        IDENTIFIER 'io'
        { '{'
        ANTT_CODE ' g '
        } '}'
        spec 'spec'
        { '{'
        ANTT_CODE ' h '
        } '}'
        for 'for'
        STRING_LITERAL '"x86_64-linux"'
        { '{'
        ANTT_CODE ' i '
        } '}'
        { '{'
        } '}'
        """,
    )

    @Test
    fun `ghost members`() = check(
        "ghost { from std.List use map };\nghost Value = { ℕ };\nghost value: { Self → ℕ };\nghost both: { A } = { b };",
        """
        ghost 'ghost'
        { '{'
        ANTT_CODE ' from std.List use map '
        } '}'
        ; ';'
        ghost 'ghost'
        IDENTIFIER 'Value'
        = '='
        { '{'
        ANTT_CODE ' ℕ '
        } '}'
        ; ';'
        ghost 'ghost'
        IDENTIFIER 'value'
        : ':'
        { '{'
        ANTT_CODE ' Self → ℕ '
        } '}'
        ; ';'
        ghost 'ghost'
        IDENTIFIER 'both'
        : ':'
        { '{'
        ANTT_CODE ' A '
        } '}'
        = '='
        { '{'
        ANTT_CODE ' b '
        } '}'
        ; ';'
        """,
    )

    @Test
    fun `prove holds antt text`() = check(
        "prove! { left + right < 256 };",
        """
        IDENTIFIER 'prove'
        ! '!'
        { '{'
        ANTT_CODE ' left + right < 256 '
        } '}'
        ; ';'
        """,
    )

    @Test
    fun `antt text ends where antt would end it`() = check(
        "ensures { f {x} \"}\" -- }\n {- } {- } -} } -} «}» b'}' a--} }",
        """
        ensures 'ensures'
        { '{'
        ANTT_CODE ' f {x} "}" -- }\n {- } {- } -} } -} «}» b'}' a--'
        } '}'
        } '}'
        """,
    )

    @Test
    fun `empty antt text`() = check(
        "requires {} ensures { }",
        """
        requires 'requires'
        { '{'
        } '}'
        ensures 'ensures'
        { '{'
        ANTT_CODE ' '
        } '}'
        """,
    )

    @Test
    fun `antt text that is never closed is code`() = check(
        "requires { a",
        """
        requires 'requires'
        { '{'
        IDENTIFIER 'a'
        """,
    )

    @Test
    fun `a clause's word is a name anywhere else`() = check(
        "let spec = total_if; if spec { always } match canceled { }",
        """
        let 'let'
        IDENTIFIER 'spec'
        = '='
        IDENTIFIER 'total_if'
        ; ';'
        if 'if'
        IDENTIFIER 'spec'
        { '{'
        IDENTIFIER 'always'
        } '}'
        match 'match'
        IDENTIFIER 'canceled'
        { '{'
        } '}'
        """,
    )

    @Test
    fun `a closure's clauses`() = check(
        "|n: u8| -> u8 requires { n < 9 } { n + 1 }; async move total_if { ⊤ } {}",
        """
        | '|'
        IDENTIFIER 'n'
        : ':'
        IDENTIFIER 'u8'
        | '|'
        -> '->'
        IDENTIFIER 'u8'
        requires 'requires'
        { '{'
        ANTT_CODE ' n < 9 '
        } '}'
        { '{'
        IDENTIFIER 'n'
        + '+'
        INTEGER_LITERAL '1'
        } '}'
        ; ';'
        async 'async'
        move 'move'
        total_if 'total_if'
        { '{'
        ANTT_CODE ' ⊤ '
        } '}'
        { '{'
        } '}'
        """,
    )

    @Test
    fun `a for loop is no clause`() = check(
        "for x in xs { y }",
        """
        for 'for'
        IDENTIFIER 'x'
        in 'in'
        IDENTIFIER 'xs'
        { '{'
        IDENTIFIER 'y'
        } '}'
        """,
    )

    @Test
    fun `the lexer starts again at any token`() {
        val text = """
            #[total]
            pub fn push(&mut self, value: T)
                requires { length self.old < 8 }
                ensures grown { self.new ≡ self.old ++ [ value ] }
            {
                ghost { from x use y };
                prove! { 1 ≡ 1 };
                self.items[self.len] = value; // done
            }
            struct Even { n: u8, ghost even: { n % 2 ≡ 0 } }
            impl Model for Even { ghost Value = { ℕ }; ghost Even = { λ n. n }; }
        """.trimIndent()
        val whole = RattleLexer().lexemes(text)
        for ((index, lexeme) in whole.withIndex()) {
            val rest = RattleLexer().lexemes(text, lexeme.start, lexeme.state)
            assertEquals("from the token $lexeme", whole.drop(index), rest)
        }
    }
}
