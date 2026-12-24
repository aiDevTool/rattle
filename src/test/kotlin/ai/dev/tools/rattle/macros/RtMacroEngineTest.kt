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

    private val format = "(\$template:expr \$(, \$argument:expr)* \$(,)?) => { builtin # format_args \$crate::fmt };"

    fun `test a built-in rule that formats`() {
        check("crate::fmt::Arguments::new(\"plain\")", format, "\"plain\"")
        check(
            "(match (&(x),) { (__argument_0,) => crate::fmt::Arguments::new(\"a\").display(__argument_0, \"b\") })",
            format, "\"a{}b\", x",
        )
        check(
            "(match (&(x), &(1 + 2),) { (__argument_0, __argument_1,) => " +
                "crate::fmt::Arguments::new(\"\").debug(__argument_1, \" \").lower_hex(__argument_0, \"\") })",
            format, "\"{1:?} {0:#x}\", x, 1 + 2",
        )
    }

    fun `test a format string's names`() {
        check(
            "(match (&(1), &(y),) { (__argument_0, __argument_1,) => " +
                "crate::fmt::Arguments::new(\"\").display(__argument_0, \"\").debug(__argument_1, \"{}\") })",
            format, "\"{x}{y:>4?}{{}}\", x = 1",
        )
        check(
            "(match (&(v), &(w),) { (__argument_0, __argument_1,) => " +
                "crate::fmt::Arguments::new(\"\").width_from(__argument_1).display(__argument_0, \"\") })",
            format, "\"{:w$}\", v",
        )
        // A hole with no argument.
        check(null, format, "\"{} {}\", x")
    }

    fun `test the built-in rules that print`() {
        val print = "(\$template:expr \$(, \$argument:expr)* \$(,)?) => { builtin # print_nl ::std::fmt::output };"
        check(
            "(match (&(x),) { (__argument_0,) => ::std::fmt::output::Arguments::begin(&mut ::std::fmt::output::Option::None, \"\")" +
                ".display(__argument_0, \"\\n\").print() })",
            print, "\"{}\", x",
        )
        val check = "(\$template:expr \$(, \$argument:expr)* \$(,)?) => { builtin # check_format };"
        check("(match (&(x),) { (__argument_0,) => () })", check, "\"{}\", x")
    }

    fun `test the other built-in rules`() {
        check("\"a + b\"", "(\$(\$token:tt)*) => { builtin # stringify };", "a + b")
        check("0u32", "() => { builtin # line };", "")
        check("\"\"", "(\$name:literal) => { builtin # env };", "\"HOME\"")
        check("true", "(\$condition:meta) => { builtin # cfg };", "test")
        check("&pin mut (make())", "(\$value:expr) => { builtin # pin };", "make()")
        check("{ check(); }", "(\$block:block) => { builtin # if_debug_assertions };", "{ check(); }")
        check("crate::option::Option::<&'static str>::None", "(\$name:literal) => { builtin # option_env \$crate::option::Option };", "\"HOME\"")
        check(null, "(\$message:expr) => { builtin # compile_error };", "\"no\"")
    }

    fun `test the built-in rule for the tests of a build`() {
        check("run! { }", "(\$callback:ident) => { builtin # with_tests };", "run")
        check("run! { }", "(\$callback:ident) => { builtin # with_io_tests };", "run")
    }

    fun `test what a compile_error asks for`() {
        val definition = RtMacroDefinition.parse("macro_rules! m { (ok) => { 1 }; (\$message:expr \$(,)?) => { builtin # compile_error }; }")!!
        assertEquals("no such thing", definition.requestedError(RtMacroTokens.read("\"no such thing\"")!!))
        assertEquals("concat!(\"a\", \"b\")", definition.requestedError(RtMacroTokens.read("concat!(\"a\", \"b\")")!!))
        assertNull(definition.requestedError(RtMacroTokens.read("ok")!!))
    }

    private fun debug(item: String): String? {
        val definition = RtMacroDefinition.parse("macro_rules! Debug { derive() (\$item:item) => { builtin # derive_debug \$crate::fmt }; }")!!
        return definition.derive(RtMacroTokens.read(item)!!, "::std")?.let { RtMacroTokens.render(it).replace(Regex("\\s+"), " ") }
    }

    /** The same tokens, whatever the spaces between them. */
    private fun same(expected: String, actual: String?) = assertEquals(expected.replace(" ", ""), actual?.replace(" ", ""))

    fun `test the built-in derive of Debug`() {
        val fmt = "fn fmt(&self, __formatter: &mut ::std::fmt::Formatter<'_>) -> ::std::fmt::Result"
        same(
            "impl ::std::fmt::Debug for Unit<> where { $fmt { match self { Self {} => return __formatter.write_str(\"Unit\"), } } }",
            debug("pub struct Unit;"),
        )
        same(
            "impl ::std::fmt::Debug for Point<> where { $fmt { match self { Self{ x: __field_0, y: __field_1, } => return " +
                "::std::fmt::derived::last(::std::fmt::derived::next(::std::fmt::derived::first(__formatter, \"Point\", \"x\", __field_0), __formatter, \"y\", __field_1), __formatter, true), } } }",
            debug("#[repr(C)] pub struct Point { pub x: u8, pub(crate) y: Map<u8, u8> }"),
        )
        same(
            "impl<'a, T: Iterator, const N: usize, > ::std::fmt::Debug for Pair<'a, T, N, > where T: ::std::fmt::Debug, for<> T::Item: ::std::fmt::Debug, T: 'a " +
                "{ $fmt { match self { Self( __field_0, __field_1, ) => return " +
                "::std::fmt::derived::last(::std::fmt::derived::next(::std::fmt::derived::first(__formatter, \"Pair\", \"\", __field_0), __formatter, \"\", __field_1), __formatter, false), } } }",
            debug("struct Pair<'a, T: Iterator = Empty, const N: usize>(&'a T::Item, [u8; N]) where T: 'a;"),
        )
        same(
            "impl<T, > ::std::fmt::Debug for Shape<T, > where T: ::std::fmt::Debug, { $fmt { match self { " +
                "Self::Dot {} => return __formatter.write_str(\"Dot\"), " +
                "Self::Circle( __field_0, ) => return ::std::fmt::derived::last(::std::fmt::derived::first(__formatter, \"Circle\", \"\", __field_0), __formatter, false), " +
                "Self::Square{ side: __field_0, } => return ::std::fmt::derived::last(::std::fmt::derived::first(__formatter, \"Square\", \"side\", __field_0), __formatter, true), " +
                "Self::Empty() => return __formatter.write_str(\"Empty\"), } } }",
            debug("enum Shape<T> { Dot, Circle(T), Square { side: T }, Empty() }"),
        )
        same("impl ::std::fmt::Debug for Never<> where { $fmt { match *self { } } }", debug("enum Never {}"))
        assertNull(debug("fn f() {}"))
    }

    fun `test a rule for a derive`() {
        val definition = RtMacroDefinition.parse("macro_rules! Named { derive() (struct \$n:ident;) => { impl \$n {} }; }")!!
        assertTrue(definition.derives)
        assertNull(definition.expand(RtMacroTokens.read("struct A;", 0)!!))
        assertEquals("impl A {}", RtMacroTokens.render(definition.derive(RtMacroTokens.read("struct A;", 0)!!)!!))
        assertNull(definition.derive(RtMacroTokens.read("enum A {}", 0)!!))
    }
}
