package ai.dev.tools.rattle.ide

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Move Statement Up and Down: whole members of a list change places. */
class RattleMoveStatementTest : BasePlatformTestCase() {
    private fun move(action: String, before: String, after: String) {
        myFixture.configureByText("lib.rt", before.trimIndent() + "\n")
        myFixture.performEditorAction(action)
        val plain = after.trimIndent().replace("<caret>", "").replace("<selection>", "").replace("</selection>", "")
        assertEquals(plain + "\n", myFixture.editor.document.text)
        myFixture.checkResult(after.trimIndent() + "\n")
    }

    private fun down(before: String, after: String) = move(IdeActions.ACTION_MOVE_STATEMENT_DOWN_ACTION, before, after)

    private fun up(before: String, after: String) = move(IdeActions.ACTION_MOVE_STATEMENT_UP_ACTION, before, after)

    private fun staysDown(text: String) = down(text, text)

    private fun staysUp(text: String) = up(text, text)

    fun `test a statement goes down`() = down(
        """
        fn f() {
            let a<caret> = 1;
            let b = 2;
            end();
        }
        """,
        """
        fn f() {
            let b = 2;
            let a<caret> = 1;
            end();
        }
        """,
    )

    fun `test a statement goes up`() = up(
        """
        fn f() {
            let a = 1;
            let b<caret> = 2;
            end();
        }
        """,
        """
        fn f() {
            let b<caret> = 2;
            let a = 1;
            end();
        }
        """,
    )

    fun `test a statement of several lines goes as one`() = down(
        """
        fn f() {
            call(<caret>
                first,
            );
            let b = 2;
            end();
        }
        """,
        """
        fn f() {
            let b = 2;
            call(<caret>
                first,
            );
            end();
        }
        """,
    )

    fun `test a statement passes one of several lines`() = up(
        """
        fn f() {
            if a {
                b();
            }
            let c<caret> = 2;
            end();
        }
        """,
        """
        fn f() {
            let c<caret> = 2;
            if a {
                b();
            }
            end();
        }
        """,
    )

    fun `test from a block's closing line the whole of it goes`() = down(
        """
        fn f() {
            if a {
                b();
            }<caret>
            let c = 2;
            end();
        }
        """,
        """
        fn f() {
            let c = 2;
            if a {
                b();
            }<caret>
            end();
        }
        """,
    )

    fun `test a statement stays in its block`() = staysDown(
        """
        fn f() {
            if a {
                b();<caret>
            }
            let c = 2;
        }
        """,
    )

    fun `test the first statement does not go up`() = staysUp(
        """
        fn f() {
            let a<caret> = 1;
            let b = 2;
        }
        """,
    )

    fun `test a body's value stays the last`() = staysUp(
        """
        fn f() -> u8 {
            let a = 1;
            a<caret>
        }
        """,
    )

    fun `test nothing goes below a body's value`() = staysDown(
        """
        fn f() -> u8 {
            let a<caret> = 1;
            a
        }
        """,
    )

    fun `test a blank line between stays`() = down(
        """
        fn f() {
            let a<caret> = 1;

            let b = 2;
            end();
        }
        """,
        """
        fn f() {
            let b = 2;

            let a<caret> = 1;
            end();
        }
        """,
    )

    fun `test a comment is passed as a member`() = down(
        """
        fn f() {
            let a<caret> = 1;
            // About b.
            let b = 2;
        }
        """,
        """
        fn f() {
            // About b.
            let a<caret> = 1;
            let b = 2;
        }
        """,
    )

    fun `test selected statements go together`() = down(
        """
        fn f() {
            <selection>let a = 1;
            let b = 2;</selection>
            let c = 3;
            end();
        }
        """,
        """
        fn f() {
            let c = 3;
            <selection>let a = 1;
            let b = 2;</selection>
            end();
        }
        """,
    )

    fun `test a function goes down with its comment and clauses`() = down(
        """
        /// The first.
        #[total]
        fn first<caret>()
            ensures { result ≡ 1 }
        {
        }

        fn second() {}
        """,
        """
        fn second() {}

        /// The first.
        #[total]
        fn first<caret>()
            ensures { result ≡ 1 }
        {
        }
        """,
    )

    fun `test a function passes one with its doc comment`() = down(
        """
        fn first<caret>() {}

        /// The second.
        /// It has two lines.
        fn second() {}

        fn third() {}
        """,
        """
        /// The second.
        /// It has two lines.
        fn second() {}

        fn first<caret>() {}

        fn third() {}
        """,
    )

    fun `test from its doc comment a function goes whole`() = down(
        """
        mod a {
            /// The first.<caret>
            fn first() {}

            fn second() {}
        }
        """,
        """
        mod a {
            fn second() {}

            /// The first.<caret>
            fn first() {}
        }
        """,
    )

    fun `test a function goes up from its body's brace`() = up(
        """
        fn first() {}

        fn second() {
            a();
        }<caret>
        """,
        """
        fn second() {
            a();
        }<caret>

        fn first() {}
        """,
    )

    fun `test a method goes inside its impl`() = down(
        """
        impl A {
            fn first<caret>(&self) {}

            fn second(&self) {}
        }
        """,
        """
        impl A {
            fn second(&self) {}

            fn first<caret>(&self) {}
        }
        """,
    )

    fun `test the last method stays in its impl`() = staysDown(
        """
        impl A {
            fn first(&self) {}

            fn second<caret>(&self) {}
        }

        fn after() {}
        """,
    )

    fun `test an arm goes down`() = down(
        """
        fn f(a: u8) -> u8 {
            match a {
                1<caret> => 2,
                3 => 4,
                _ => 0,
            }
        }
        """,
        """
        fn f(a: u8) -> u8 {
            match a {
                3 => 4,
                1<caret> => 2,
                _ => 0,
            }
        }
        """,
    )

    fun `test the last arm without a comma gets one`() = up(
        """
        fn f(a: u8) -> u8 {
            match a {
                1 => 2,
                _<caret> => 0
            }
        }
        """,
        """
        fn f(a: u8) -> u8 {
            match a {
                _<caret> => 0,
                1 => 2,
            }
        }
        """,
    )

    fun `test an arm with a block passes without a comma`() = up(
        """
        fn f(a: u8) {
            match a {
                1 => {
                    one();
                }
                _<caret> => {
                    other();
                }
            }
        }
        """,
        """
        fn f(a: u8) {
            match a {
                _<caret> => {
                    other();
                }
                1 => {
                    one();
                }
            }
        }
        """,
    )

    fun `test a field goes down`() = down(
        """
        struct Point {
            x<caret>: u8,
            y: u8,
        }
        """,
        """
        struct Point {
            y: u8,
            x<caret>: u8,
        }
        """,
    )

    fun `test the last field without a comma gets one`() = down(
        """
        struct Point {
            x<caret>: u8,
            y: u8
        }
        """,
        """
        struct Point {
            y: u8,
            x<caret>: u8,
        }
        """,
    )

    fun `test a variant goes up with its attribute`() = up(
        """
        enum Flow {
            Continue,
            #[last]
            Break<caret> { code: u8 },
        }
        """,
        """
        enum Flow {
            #[last]
            Break<caret> { code: u8 },
            Continue,
        }
        """,
    )

    fun `test an argument on its own line goes down`() = down(
        """
        fn f() {
            call(
                first<caret>,
                second,
            );
        }
        """,
        """
        fn f() {
            call(
                second,
                first<caret>,
            );
        }
        """,
    )

    fun `test the last argument stays in its call`() = staysDown(
        """
        fn f() {
            call(
                first,
                second<caret>,
            );
            after();
        }
        """,
    )

    fun `test a parameter goes up`() = up(
        """
        fn f(
            first: u8,
            second<caret>: u8,
        ) {
        }
        """,
        """
        fn f(
            second<caret>: u8,
            first: u8,
        ) {
        }
        """,
    )

    fun `test a field of a literal goes down`() = down(
        """
        fn f() -> Point {
            Point {
                x<caret>: 1,
                y: 2,
            }
        }
        """,
        """
        fn f() -> Point {
            Point {
                y: 2,
                x<caret>: 1,
            }
        }
        """,
    )

    fun `test a name of a use group goes down`() = down(
        """
        use a::{
            first<caret>,
            second,
        };
        """,
        """
        use a::{
            second,
            first<caret>,
        };
        """,
    )

    fun `test a use line goes up`() = up(
        """
        use a::first;
        use a::second<caret>;
        """,
        """
        use a::second<caret>;
        use a::first;
        """,
    )

    fun `test a clause goes down`() = down(
        """
        fn f(a: u8) -> u8
            requires<caret> { a < 9 }
            ensures { result ≡ a }
        {
            a
        }
        """,
        """
        fn f(a: u8) -> u8
            ensures { result ≡ a }
            requires<caret> { a < 9 }
        {
            a
        }
        """,
    )

    fun `test the first clause does not leave its function`() = staysUp(
        """
        fn before() {}

        fn f(a: u8) -> u8
            requires<caret> { a < 9 }
            ensures { result ≡ a }
        {
            a
        }
        """,
    )

    fun `test the last clause does not enter the body`() = staysDown(
        """
        fn f(a: u8) -> u8
            requires { a < 9 }
            ensures<caret> { result ≡ a }
        {
            a
        }
        """,
    )

    fun `test a clause of several lines goes as one`() = up(
        """
        fn f(a: u8) -> u8
            requires { a < 9 }
            ensures {
                result ≡ a<caret>
            }
        {
            a
        }
        """,
        """
        fn f(a: u8) -> u8
            ensures {
                result ≡ a<caret>
            }
            requires { a < 9 }
        {
            a
        }
        """,
    )

    fun `test statements that share a line go together`() = down(
        """
        fn f() {
            a();<caret> b();
            c();
            end();
        }
        """,
        """
        fn f() {
            c();
            a();<caret> b();
            end();
        }
        """,
    )

    fun `test an argument that shares its line moves its statement`() = down(
        """
        fn f() {
            call(first<caret>, second);
            other();
            end();
        }
        """,
        """
        fn f() {
            other();
            call(first<caret>, second);
            end();
        }
        """,
    )

    fun `test the only argument stays in its call`() = staysDown(
        """
        fn f() {
            call(
                first<caret>,
            );
            other();
        }
        """,
    )

    fun `test a blank line does not move a member`() = down(
        """
        fn f() {
            a();
        <caret>
            b();
        }
        """,
        """
        fn f() {
            a();
            b();
        <caret>
        }
        """,
    )

    fun `test a statement with a comment after it goes with the comment`() = down(
        """
        fn f() {
            a();<caret> // First.
            b();
            end();
        }
        """,
        """
        fn f() {
            b();
            a();<caret> // First.
            end();
        }
        """,
    )

    fun `test the last item of a file goes up`() = up(
        """
        const A: u8 = 1;
        const B<caret>: u8 = 2;
        """,
        """
        const B<caret>: u8 = 2;
        const A: u8 = 1;
        """,
    )
}
