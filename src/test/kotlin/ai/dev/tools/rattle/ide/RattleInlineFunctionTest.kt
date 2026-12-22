package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.refactoring.RattleInlineFunctionHandler
import ai.dev.tools.rattle.psi.RtFunction
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.util.CommonRefactoringUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Inline Function: a body in place of its calls, and what it refuses. */
class RattleInlineFunctionTest : BasePlatformTestCase() {
    /** The function of that name that has a body. */
    private fun function(name: String): RtFunction =
        PsiTreeUtil.findChildrenOfType(myFixture.file, RtFunction::class.java).first { it.name == name && it.block != null }

    /** With a caret in [before], only the call there is replaced. Without one, every call is. */
    private fun inline(before: String, after: String, name: String = "it") {
        myFixture.configureByText("lib.rt", before.trimIndent())
        RattleInlineFunctionHandler().inlineElement(project, myFixture.editor, function(name))
        myFixture.checkResult(after.trimIndent())
    }

    private fun refused(text: String, message: String, name: String = "it") {
        myFixture.configureByText("lib.rt", text.trimIndent())
        assertTrue(RattleInlineFunctionHandler().canInlineElement(function(name)))
        try {
            RattleInlineFunctionHandler().inlineElement(project, myFixture.editor, function(name))
            fail("it went through:\n" + myFixture.file.text)
        } catch (refusal: CommonRefactoringUtil.RefactoringErrorHintException) {
            assertTrue(refusal.message, message in refusal.message.orEmpty())
        }
    }

    fun `test a value in place of every call`() = inline(
        """
        fn it(a: u8) -> u8 { a + 1 }

        fn f(x: u8) -> u8 {
            let y = it(x);
            it(y) * 2
        }
        """,
        """
        fn f(x: u8) -> u8 {
            let y = x + 1;
            (y + 1) * 2
        }
        """,
    )

    fun `test only the call at the caret`() = inline(
        """
        fn it(a: u8) -> u8 { a + 1 }

        fn f(x: u8) -> u8 {
            let y = i<caret>t(x);
            it(y)
        }
        """,
        """
        fn it(a: u8) -> u8 { a + 1 }

        fn f(x: u8) -> u8 {
            let y = x + 1;
            it(y)
        }
        """,
    )

    fun `test an argument that is computed is kept in a variable`() = inline(
        """
        fn it(a: u8) -> u8 { a + a }

        fn f(x: u8) -> u8 {
            it(make(x))
        }
        """,
        """
        fn f(x: u8) -> u8 {
            {
                let a = make(x);
                a + a
            }
        }
        """,
    )

    fun `test statements go in a block`() = inline(
        """
        fn it(a: u8) -> u8 {
            let b = a * 2;
            b + 1
        }

        fn f(x: u8) -> u8 {
            let y = it(x);
            y
        }
        """,
        """
        fn f(x: u8) -> u8 {
            let y = {
                let b = x * 2;
                b + 1
            };
            y
        }
        """,
    )

    fun `test a parameter that is changed gets its own variable`() = inline(
        """
        fn it(mut a: u8) -> u8 {
            a += 1;
            a
        }

        fn f(x: u8) -> u8 {
            it(x)
        }
        """,
        """
        fn f(x: u8) -> u8 {
            {
                let mut a = x;
                a += 1;
                a
            }
        }
        """,
    )

    fun `test an argument of the parameter's own name`() = inline(
        """
        fn it(a: u8, b: u8) -> u8 { a - b }

        fn f(a: u8, b: u8) -> u8 {
            it(a, b)
        }
        """,
        """
        fn f(a: u8, b: u8) -> u8 {
            a - b
        }
        """,
    )

    fun `test a method's receiver stands for self`() = inline(
        """
        struct Meter { value: u16 }

        impl Meter {
            fn it(&self, by: u16) -> u16 { self.value * by }
        }

        fn f(m: Meter) -> u16 {
            m.it(2) + 1
        }
        """,
        """
        struct Meter { value: u16 }

        impl Meter {
        }

        fn f(m: Meter) -> u16 {
            (m.value * 2) + 1
        }
        """,
    )

    fun `test a body of no statement`() = inline(
        """
        fn it() {}

        fn f() {
            it();
        }
        """,
        """
        fn f() {
            ();
        }
        """,
    )

    fun `test no inline of a function with a contract`() = refused(
        """
        fn it(a: u8) -> u8
            requires { a < 255 }
        { a + 1 }
        fn f() -> u8 { it(1) }
        """,
        "'it' has a contract",
    )

    fun `test no inline of an early return`() = refused(
        "fn it(a: u8) -> u8 { if a == 0 { return 1; } a }\nfn f() -> u8 { it(1) }",
        "'it' has a 'return'",
    )

    fun `test no inline of a question mark`() = refused(
        "fn it(a: Option<u8>) -> Option<u8> { let b = a?; Some(b) }\nfn f() -> Option<u8> { it(None) }",
        "'it' has a '?'",
    )

    fun `test no inline of a function that calls itself`() = refused(
        "fn it(a: u8) -> u8 { if a == 0 { 0 } else { it(a - 1) } }\nfn f() -> u8 { it(1) }",
        "'it' calls itself",
    )

    fun `test no inline of what is used as a value`() = refused(
        "fn it(a: u8) -> u8 { a }\nfn f() { let g = it; }",
        "'it' is used as a value",
    )

    fun `test no inline of what is never called`() = refused("fn it() {}", "'it' is never called")

    fun `test no inline of a generic function`() = refused("fn it<T>(a: T) -> T { a }\nfn f() -> u8 { it(1) }", "'it' has generic parameters")

    fun `test no inline from another module`() = refused(
        "fn it() -> u8 { 1 }\nmod inner { fn f() -> u8 { super::it() } }",
        "'it' is called from another module",
    )

    fun `test an argument that names a variable of the body is computed first`() = inline(
        """
        fn it(a: u8) -> u8 {
            let b = 2;
            a + b
        }

        fn f(b: u8) -> u8 {
            it(b)
        }
        """,
        """
        fn f(b: u8) -> u8 {
            {
                let a = b;
                let b = 2;
                a + b
            }
        }
        """,
    )

    fun `test no inline when a receiver would be computed twice`() = refused(
        """
        struct Meter { value: u16 }
        impl Meter { fn it(&self) -> u16 { self.value + self.value } }
        fn make() -> Meter { loop {} }
        fn f() -> u16 { make().it() }
        """,
        "would be computed more than once",
    )

    fun `test no inline of a trait's method`() = refused(
        """
        trait Show { fn it(&self) -> u8; }
        struct A;
        impl Show for A { fn it(&self) -> u8 { 1 } }
        fn f(a: A) -> u8 { a.it() }
        """,
        "is a trait's method",
    )
}
