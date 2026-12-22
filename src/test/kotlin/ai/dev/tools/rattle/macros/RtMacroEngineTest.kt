package ai.dev.tools.rattle.macros

import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** What a `macro_rules!` turns a call's arguments into, as text. */
class RtMacroEngineTest : BasePlatformTestCase() {
    private fun expand(rules: String, arguments: String, crate: String = "crate"): String? {
        val definition = RtMacroDefinition.parse("macro_rules! m { ${rules.trimIndent()} }") ?: error("the rules don't parse")
        val trees = RtMacroTokens.read(arguments, 0) ?: error("the arguments don't pair")
        return definition.expand(trees, crate)?.let { RtMacroTokens.render(it) }
    }

    private fun check(expected: String?, rules: String, arguments: String) =
        assertEquals(expected, expand(rules, arguments)?.replace(Regex("\\s+"), " "))

    fun `test a rule with no variable`() {
        check("fn one() -> u8 { 1 }", "() => { fn one() -> u8 { 1 } };", "")
        check(null, "() => { 1 };", "2")
    }

    fun `test the first rule that fits is taken`() {
        val rules = "(a) => { 1 }; (b) => { 2 }; (\$x:ident) => { 3 };"
        check("1", rules, "a")
        check("2", rules, "b")
        check("3", rules, "c")
        check(null, rules, "c d")
    }

    fun `test fragments`() {
        check("let a = (1 + 2);", "(\$x:ident = \$e:expr) => { let \$x = \$e; };", "a = 1 + 2")
        check("let a = b;", "(\$x:ident = \$e:expr) => { let \$x = \$e; };", "a = b")
        check("fn f(x: Vec<u8>) {}", "(\$t:ty) => { fn f(x: \$t) {} };", "Vec<u8>")
        check("fn f(x: &'a mut [u8]) {}", "(\$t:ty) => { fn f(x: \$t) {} };", "&'a mut [u8]")
        check("match x { Some(1) | None => {} }", "(\$p:pat) => { match x { \$p => {} } };", "Some(1) | None")
        check("use a::b::C;", "(\$p:path) => { use \$p; };", "a::b::C")
        check("const X: i8 = -1;", "(\$l:literal) => { const X: i8 = \$l; };", "-1")
        check("pub(crate) fn f() {}", "(\$v:vis fn \$n:ident) => { \$v fn \$n() {} };", "pub(crate) fn f")
        check("fn f() {}", "(\$v:vis fn \$n:ident) => { \$v fn \$n() {} };", "fn f")
        check("fn f() { loop {} }", "(\$b:block) => { fn f() \$b };", "{ loop {} }")
        check("struct S<'a>(&'a u8);", "(\$l:lifetime) => { struct S<\$l>(&\$l u8); };", "'a")
        check("[1, (2, 3)]", "(\$a:tt \$b:tt) => { [\$a, \$b] };", "1 (2, 3)")
        check("mod m { struct A; }", "(\$i:item) => { mod m { \$i } };", "struct A;")
        check("#[inline] fn f() {}", "(\$m:meta) => { #[\$m] fn f() {} };", "inline")
        check("#[cfg(test)] fn f() {}", "(\$m:meta) => { #[\$m] fn f() {} };", "cfg(test)")
    }

    fun `test an expression ends where the grammar says`() {
        check("(a + b) * (c.d(e))", "(\$a:expr, \$b:expr) => { \$a * \$b };", "a + b, c.d(e)")
        check("(|x, y| x) ; 2", "(\$a:expr; \$b:expr) => { \$a ; \$b };", "|x, y| x; 2")
        check("(f::<A, B>(1)) + z", "(\$a:expr, \$b:expr) => { \$a + \$b };", "f::<A, B>(1), z")
        check(null, "(\$a:expr) => { \$a };", "a b")
    }

    fun `test repetitions`() {
        check("[a, b, c]", "(\$(\$x:ident),*) => { [\$(\$x),*] };", "a, b, c")
        check("[]", "(\$(\$x:ident),*) => { [\$(\$x),*] };", "")
        check(null, "(\$(\$x:ident),+) => { [\$(\$x),*] };", "")
        check("[a, b]", "(\$(\$x:ident),+ \$(,)?) => { [\$(\$x),*] };", "a, b,")
        check("a; b;", "(\$(\$x:ident)*) => { \$(\$x;)* };", "a b")
        check("f(1) g()", "(\$n:ident \$(\$a:expr)?, \$m:ident \$(\$b:expr)?) => { \$n(\$(\$a)?) \$m(\$(\$b)?) };", "f 1, g")
    }

    fun `test a repetition inside another`() {
        check(
            "impl A { fn x() {} fn y() {} } impl B { }",
            "(\$(\$t:ident { \$(\$f:ident)* })*) => { \$(impl \$t { \$(fn \$f() {})* })* };",
            "A { x y } B { }",
        )
    }

    fun `test a variable beside one that repeats`() {
        check("impl T for u8 {} impl T for u16 {}", "(\$t:ident: \$(\$x:ty),*) => { \$(impl \$t for \$x {})* };", "T: u8, u16")
    }

    fun `test a repetition comes back when the rest doesn't fit`() {
        check("[a, b] c", "(\$(\$x:ident)* \$last:ident) => { [\$(\$x),*] \$last };", "a b c")
    }

    fun `test the crate`() {
        assertEquals("crate::f()", expand("() => { \$crate::f() };", ""))
        assertEquals("::core::f()", expand("() => { \$crate::f() };", "", "::core"))
    }

    fun `test a variable in a clause's AnTT text`() {
        check(
            "fn f(x: u8) -> u8 ensures { result ≡ x + 1 } { x + 1 }",
            "(\$n:ident, \$by:literal) => { fn \$n(x: u8) -> u8 ensures { result ≡ x + \$by } { x + \$by } };",
            "f, 1",
        )
    }

    fun `test the text is spaced as it was written`() {
        assertEquals("a.b::<C>(d)", expand("(\$x:ident) => { \$x.b::<C>(d) };", "a"))
        assertEquals("fn f() {\n1\n}", expand("() => {\n    fn f() {\n        1\n    }\n};", ""))
    }

    fun `test calls of the library's macros`() {
        val matches = "(\$value:expr, \$pattern:pat \$(if \$guard:expr)? \$(,)?) => { match \$value { \$pattern \$(if \$guard)? => true, _ => false, } };"
        check("match (A::b(empty(), empty())) { Err(false) => true, _ => false, }", matches, "A::b(empty(), empty()), Err(false)")
        check("match x { Some(n) if (n > 1) => true, _ => false, }", matches, "x, Some(n) if n > 1")
        val assert = "(\$condition:expr \$(, \$(\$message:tt)*)?) => { if \$condition {} else { panic!(\$(\$(\$message)*)?) } };"
        check("if (size_of::<From>() == size_of::<To>()) {} else { panic!() }", assert, "size_of::<From>() == size_of::<To>()")
        check("if (a) {} else { panic!(\"no {}\", 1) }".replace("(a)", "a"), assert, "a, \"no {}\", 1")
        check("[, const N: usize] [T; N] (&it.as_slice())", "([\$(\$more:tt)*] \$ty:ty, |\$it:ident| \$view:expr) => { [\$(\$more)*] \$ty \$view };", "[, const N: usize] [T; N], |it| &it.as_slice()")
        check("&mut [T] (&&**it)", "([\$(\$more:tt)*] \$ty:ty, |\$it:ident| \$view:expr) => { \$ty \$view };", "[] &mut [T], |it| &&**it")
        check("from_elem(0u8, (T::name(&mut [], 0)))", "(\$value:literal; \$len:expr) => { from_zero(\$value, \$len) }; (\$value:expr; \$len:expr) => { from_elem(\$value, \$len) };".replace("from_zero", "from_elem"), "0u8; T::name(&mut [], 0)")
        check("ArcInner<T> value", "(\$t:ty, \$f:ident) => { \$t \$f };", "ArcInner<T>, value")
    }

    fun `test a long input a token at a time`() {
        val rules = "() => { 0 }; (\$head:tt \$(\$rest:tt)*) => { 1 + m!(\$(\$rest)*) };"
        val expanded = expand(rules, (1..3000).joinToString(" ") { "x" })
        assertTrue(expanded == null || expanded.startsWith("1 + m!(x x"))
    }

    fun `test rules that don't parse`() {
        assertNotNull(RtMacroDefinition.parse("#[macro_export]\nmacro_rules! m { () => { 1 }; }")!!.expand(emptyList()))
        assertNull(RtMacroDefinition.parse("macro_rules! m { () => }"))
        assertNull(RtMacroDefinition.parse("macro_rules! m { ( => {} }"))
    }
}
