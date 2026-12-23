package ai.dev.tools.rattle.ide

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** The indents that Reformat Code gives, and where Enter puts the caret. */
class RattleFormatterTest : BasePlatformTestCase() {
    private fun formatted(text: String): String {
        myFixture.configureByText("lib.rt", text)
        WriteCommandAction.runWriteCommandAction(project) {
            CodeStyleManager.getInstance(project).reformatText(myFixture.file, 0, myFixture.file.textLength)
        }
        return myFixture.file.text
    }

    /** Takes every indent away, formats, and expects the text as it was. */
    private fun restores(text: String) {
        val expected = text.trimIndent()
        assertEquals(expected, formatted(expected.lines().joinToString("\n") { it.trimStart() }))
        // And it stays so.
        assertEquals(expected, formatted(expected))
    }

    fun `test the indent of the code style is followed`() {
        val settings = com.intellij.application.options.CodeStyle.getSettings(project)
        val options = settings.getCommonSettings(ai.dev.tools.rattle.lang.RattleLanguage).indentOptions!!
        val size = options.INDENT_SIZE
        options.INDENT_SIZE = 2
        try {
            assertEquals(
                "fn find(key: u32) -> u32\n  ensures { result ≡ key }\n{\n  if key > 0 {\n    go();\n  }\n  key\n}\n",
                formatted("fn find(key: u32) -> u32\nensures { result ≡ key }\n{\nif key > 0 {\ngo();\n}\nkey\n}\n"),
            )
        } finally {
            options.INDENT_SIZE = size
        }
    }

    fun `test the code style has a page with the indents`() {
        val provider = com.intellij.psi.codeStyle.LanguageCodeStyleSettingsProvider.forLanguage(ai.dev.tools.rattle.lang.RattleLanguage)!!
        assertNotNull(provider.indentOptionsEditor)
        val settings = com.intellij.application.options.CodeStyle.getSettings(project)
        val configurable = provider.createConfigurable(settings, settings.clone())
        assertEquals("Rattle", configurable.displayName)
        assertEquals(4, settings.getCommonSettings(ai.dev.tools.rattle.lang.RattleLanguage).indentOptions!!.INDENT_SIZE)
    }

    fun `test a function's body`() = restores(
        """
        fn find(key: u32) -> u32 {
            let found = key;
            found
        }
        """,
    )

    fun `test blocks in blocks`() = restores(
        """
        fn f(n: u32) -> u32 {
            if n > 1 {
                while n > 2 {
                    loop {
                        break;
                    }
                }
            } else if n == 1 {
                return 1;
            } else {
                for i in 0..n {
                    g(i);
                }
            }
            n
        }
        """,
    )

    fun `test a function's clauses`() = restores(
        """
        pub fn small(limit: u32) -> u32
            requires { limit < 9 }
            ensures { result ≡ specs.below limit }
        {
            limit
        }
        """,
    )

    fun `test where and the clauses after it`() = restores(
        """
        pub fn into_raw<T>(boxed: Box<T>) -> *mut T
        where
            T: Drop,
            ensures* { specs.value_at result }
        {
            boxed.0
        }
        """,
    )

    fun `test a logic clause`() = restores(
        """
        pub unsafe fn alloc<level l>(layout: Layout) -> *mut u8
            logic l
            ghost shape: { specs.layout.Shape }
        {
            make(layout)
        }
        """,
    )

    fun `test a struct, an enum and a trait`() = restores(
        """
        pub struct Stack<T> {
            slots: [T; 8],
            len: usize,
            ghost packed: { len ≤ 8 },
        }

        enum Flow {
            Continue,
            Break { code: u8 },
        }

        trait Area {
            const SIDES: u8;
            fn area(&self) -> u8;
        }
        """,
    )

    fun `test an impl and a module`() = restores(
        """
        mod shapes {
            impl Area for Square {
                const SIDES: u8 = 4;

                fn area(&self) -> u8 {
                    self.side * self.side
                }
            }
        }
        """,
    )

    fun `test a match`() = restores(
        """
        fn f(flow: Flow) -> u8 {
            match flow {
                Flow::Continue => 0,
                Flow::Break { code } => {
                    code
                }
                _ if flow.is_odd() => 1,
            }
        }
        """,
    )

    fun `test an arm whose value moved down`() = restores(
        """
        fn f(term: Term) {
            match term {
                Term::Type(ty) | Term::FixedArray(ty, _) =>
                    {
                        use_index(ty);
                    }
                PatternKind::Construct(variant, fields)
                    if !self.is_array_pattern(pattern) =>
                    {
                        go(fields);
                    }
                2 if self.calls_left > 0
                    && !self.callees.is_empty() =>
                {
                    stop();
                }
                Term::Other =>
                    long_function_name(term),
            }
        }
        """,
    )

    fun `test arguments and parameters on their own lines`() = restores(
        """
        fn long(
            first: u32,
            second: u32,
        ) -> u32 {
            call(
                first,
                other(
                    second,
                ),
            )
        }
        """,
    )

    fun `test a struct literal, an array and a tuple`() = restores(
        """
        fn f() -> Point {
            let all = [
                1,
                2,
            ];
            let pair = (
                all,
                3,
            );
            Point {
                x: 1,
                y: 2,
            }
        }
        """,
    )

    fun `test a let that goes on`() = restores(
        """
        fn f() {
            let value =
                compute_something_long();
            let sum = first
                + second
                + third;
            let ok = one
                && two
                    .checked()
                && three(
                    four,
                );
        }
        """,
    )

    fun `test a chain`() = restores(
        """
        fn f() {
            let found = items
                .iter()
                .map(|item| {
                    item.size
                })
                .sum();
            compile(arguments)?
                .link(
                    limits,
                )
                .map_err(|error| wrap(error))?;
        }
        """,
    )

    fun `test a chain under a bracket that closes on its own line`() = restores(
        """
        fn f() {
            executable_from(
                &program.units,
            )
            .ok()?
            .to_vec();
            let after = RefStr {
                bytes: rest,
            }
            .split_first_char()
            .1;
            self.check(Range {
                start: address,
            })
            .is_ok();
            self.cite(
                library,
            )?
            .apply(depth)
        }
        """,
    )

    fun `test a closure`() = restores(
        """
        fn f() {
            run(|errors| {
                render(errors);
            });
            run(
                |errors|
                    panics_only_if { ⊥ }
                { render(errors) },
            );
        }
        """,
    )

    fun `test let else`() = restores(
        """
        fn f(node: Node) {
            let Some(first) = node.first() else {
                return;
            };
            let (Syntax(Form::Binary), [left, right]) = (node.kind, node.parts)
            else {
                return;
            };
        }
        """,
    )

    fun `test comments stand with what they are about`() = restores(
        """
        /// A doc comment.
        // And a plain one.
        fn f() {
            // First.
            let a = 1;
            /* Second. */
            let ok = a
                // Why the next holds.
                && b;
        }
        """,
    )

    fun `test attributes`() = restores(
        """
        #[derive(Clone)]
        pub struct Held {
            #[skip]
            field: u8,
        }

        impl Held {
            #[inline]
            #[total]
            pub fn get(&self) -> u8 {
                self.field
            }
        }
        """,
    )

    fun `test generics and bounds on their own lines`() = restores(
        """
        fn f<
            T,
            U,
        >(value: Map<
            T,
            U,
        >) {
        }
        """,
    )

    fun `test use groups`() = restores(
        """
        use crate::document::{
            Document,
            Gap,
        };
        """,
    )

    fun `test a prove and a ghost block`() = restores(
        """
        ghost { from native.List use length };

        fn f(n: u32) {
            prove! { n ≡ n };
            for i in 0..n {
                step(i);
            }
        }
        """,
    )

    // What stays as it is written

    fun `test line breaks stay`() {
        assertEquals("fn f() { a; b }\n\n\nfn g() {}", formatted("fn f() { a; b }\n\n\nfn g() {}"))
    }

    fun `test a text of several lines keeps its lines`() {
        assertEquals(
            "fn f() {\n    let s = \"one\ntwo\n  three\";\n}",
            formatted("fn f() {\nlet s = \"one\ntwo\n  three\";\n}"),
        )
    }

    fun `test the text of a clause stays as it is written`() {
        // Rattle's own formatter keeps every byte between a clause's braces.
        assertEquals(
            "fn f()\n    ensures {\n    a\n      → b\n}\n{\n}",
            formatted("fn f()\nensures {\n    a\n      → b\n}\n{\n}"),
        )
        val tidy = "fn f()\n    ensures {\n        a\n          → b\n    }\n{\n}"
        assertEquals(tidy, formatted(tidy))
    }

    fun `test a text that begins a line keeps its lines`() {
        assertEquals(
            "fn f() {\n    push(\n        \"one\n  two\nthree\",\n    );\n}",
            formatted("fn f() {\npush(\n\"one\n  two\nthree\",\n);\n}"),
        )
    }

    fun `test a raw text that begins a line keeps its lines`() {
        assertEquals(
            "fn f() {\n    push(\n        r#\"one\n  two\"#,\n    );\n}",
            formatted("fn f() {\npush(\nr#\"one\n  two\"#,\n);\n}"),
        )
    }

    fun `test a macro's tokens stay as they are written`() {
        // Rattle's own formatter does not lay out a macro's arguments either.
        assertEquals(
            "fn f() {\n    ring! {\n    north calls east;\n}\n}",
            formatted("fn f() {\nring! {\n    north calls east;\n}\n}"),
        )
        val tidy = "fn f() {\n    ring! {\n        north calls east;\n    }\n}"
        assertEquals(tidy, formatted(tidy))
    }

    fun `test a macro's tokens with a text of several lines stay`() {
        assertEquals(
            "fn f() {\n    ring! {\n    north \"a\nb\";\n}\n}",
            formatted("fn f() {\nring! {\n    north \"a\nb\";\n}\n}"),
        )
    }

    fun `test a block comment moves as one`() {
        assertEquals(
            "fn f() {\n    /* one\n       two */\n    a\n}",
            formatted("fn f() {\n/* one\n   two */\na\n}"),
        )
    }

    fun `test a macro's rules stay`() {
        val text = "macro_rules! twice {\n  (\$count:ident) => {\n        \$count += 1;\n  };\n}"
        assertEquals(text, formatted(text))
    }

    fun `test a file that is formatted stays`() {
        val text = "//! About.\n\nuse a::b;\n\npub const LIMIT: u32 = 9;\n\npub fn f() -> u32 {\n    LIMIT\n}\n"
        assertEquals(text, formatted(text))
    }

    // Enter

    private fun enter(before: String, after: String) {
        myFixture.configureByText("lib.rt", before)
        myFixture.type('\n')
        myFixture.checkResult(after)
    }

    fun `test enter in a body`() = enter("fn f() {<caret>}", "fn f() {\n    <caret>\n}")

    fun `test enter after a statement`() = enter("fn f() {\n    let a = 1;<caret>\n}", "fn f() {\n    let a = 1;\n    <caret>\n}")

    fun `test enter in a nested block`() = enter(
        "fn f() {\n    if a {<caret>}\n}",
        "fn f() {\n    if a {\n        <caret>\n    }\n}",
    )

    fun `test enter in a struct`() = enter("struct S {<caret>}", "struct S {\n    <caret>\n}")

    fun `test enter after a field`() = enter("struct S {\n    a: u8,<caret>\n}", "struct S {\n    a: u8,\n    <caret>\n}")

    fun `test enter in arguments`() = enter("fn f() {\n    call(<caret>)\n}", "fn f() {\n    call(\n        <caret>\n    )\n}")

    fun `test enter in a match`() = enter(
        "fn f() {\n    match a {<caret>}\n}",
        "fn f() {\n    match a {\n        <caret>\n    }\n}",
    )

    fun `test enter after an arm`() = enter(
        "fn f() {\n    match a {\n        1 => 2,<caret>\n    }\n}",
        "fn f() {\n    match a {\n        1 => 2,\n        <caret>\n    }\n}",
    )

    fun `test enter after a function's head`() = enter(
        "pub fn small(limit: u32) -> u32<caret>\n{\n}",
        "pub fn small(limit: u32) -> u32\n    <caret>\n{\n}",
    )

    fun `test enter after a clause`() = enter(
        "pub fn small(limit: u32) -> u32\n    requires { limit < 9 }<caret>\n{\n}",
        "pub fn small(limit: u32) -> u32\n    requires { limit < 9 }\n    <caret>\n{\n}",
    )

    fun `test enter between items`() = enter("fn f() {}<caret>\nfn g() {}", "fn f() {}\n<caret>\nfn g() {}")

    fun `test enter in an impl`() = enter("impl A {<caret>}", "impl A {\n    <caret>\n}")

    fun `test enter in a body without its brace`() = enter("fn f() {<caret>", "fn f() {\n    <caret>\n}")

    fun `test the spaces of a line`() {
        assertEquals("fn add(a: u8, b: u8) -> u8 { a + b }\n", formatted("fn add ( a:u8,b :u8 )->u8{a+b}\n"))
        assertEquals("let x: Vec<u8> = make::<u8>(1, 2);\n".let { "fn f() {\n    $it}\n" }, formatted("fn f() {\n    let  x :Vec< u8 >=make ::< u8 > ( 1 ,2 ) ;\n}\n"))
        assertEquals("struct Point { x: u8, y: u8 }\n", formatted("struct Point{x:u8,y:u8}\n"))
        assertEquals("fn f(p: &mut Point) { p.x = !p.y; }\n", formatted("fn f(p:& mut Point){p . x=! p . y ;}\n"))
        assertEquals("use a::b::{c, d};\n", formatted("use a :: b :: { c,d } ;\n"))
        assertEquals("impl<T: Clone> Trait for Vec<T> {}\n", formatted("impl< T :Clone >Trait for Vec< T >{}\n"))
    }

    fun `test the spaces of matches and closures`() {
        assertEquals(
            "fn f(o: Option<u8>) -> u8 {\n    match o {\n        Some(x) if x > 1 => x,\n        _ => 0,\n    }\n}\n",
            formatted("fn f(o:Option<u8>)->u8 {\n    match o{\n        Some( x )if x>1=>x ,\n        _=>0,\n    }\n}\n"),
        )
        assertEquals("fn f() { let g = |a, b| a + b; }\n", formatted("fn f() { let g=| a,b |a+b; }\n"))
    }

    fun `test what the formatter copies keeps its spaces`() {
        // A macro's tokens, a clause's text, a comment and an item with a derive.
        val kept = "m!(a  ,b);\nfn f() requires { a  ≡ b } {} //  note\n#[derive(Clone)]\nstruct P{x:u8}\n"
        assertEquals(kept, formatted(kept))
    }

    fun `test line breaks and blank lines stay`() {
        val text = "fn f(\n    a: u8,\n\n\n    b: u8,\n) {}\n"
        assertEquals(text, formatted(text))
    }
}
