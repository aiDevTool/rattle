package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.refactoring.RattleChangeSignatureHandler
import ai.dev.tools.rattle.ide.refactoring.RattleParameterChange
import ai.dev.tools.rattle.ide.refactoring.RattleSignature
import com.intellij.lang.LanguageRefactoringSupport
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.refactoring.util.CommonRefactoringUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Change Signature: the function, the methods that have to agree with it, and every call. */
class RattleChangeSignatureTest : BasePlatformTestCase() {
    override fun tearDown() {
        try {
            RattleChangeSignatureHandler.changeInTests = null
        } finally {
            super.tearDown()
        }
    }

    private fun run(change: (RattleSignature) -> RattleSignature) {
        RattleChangeSignatureHandler.changeInTests = change
        val support = LanguageRefactoringSupport.getInstance().forContext(myFixture.file) ?: error("no refactoring support for ${myFixture.file.language}")
        val handler = support.changeSignatureHandler ?: error("no handler in ${support.javaClass}")
        handler.invoke(project, myFixture.editor, myFixture.file, DataContext.EMPTY_CONTEXT)
    }

    private fun change(before: String, after: String, change: (RattleSignature) -> RattleSignature) {
        myFixture.configureByText("lib.rt", before.trimIndent())
        run(change)
        myFixture.checkResult(after.trimIndent())
    }

    private fun refused(text: String, message: String, change: (RattleSignature) -> RattleSignature) {
        myFixture.configureByText("lib.rt", text.trimIndent())
        try {
            run(change)
            fail("it went through:\n" + myFixture.file.text)
        } catch (refusal: CommonRefactoringUtil.RefactoringErrorHintException) {
            assertTrue(refusal.message, message in refusal.message.orEmpty())
        }
        assertEquals(text.trimIndent().replace("<caret>", ""), myFixture.file.text)
    }

    private fun RattleSignature.order(vararg places: Int) = RattleSignature(name, places.map { parameters[it] }, returnType)

    private fun RattleSignature.with(parameter: RattleParameterChange, at: Int = parameters.size) =
        RattleSignature(name, parameters.take(at) + parameter + parameters.drop(at), returnType)

    private fun RattleSignature.renamed(place: Int, to: String, type: String? = null) = RattleSignature(
        name,
        parameters.mapIndexed { index, it -> if (index == place) RattleParameterChange(it.old, to, type ?: it.type) else it },
        returnType,
    )

    fun `test the parameters in another order`() = change(
        """
        fn s<caret>ub(a: u8, b: u16) -> u16 { a as u16 - b }

        fn f() -> u16 {
            sub(1, 2) + sub(sub(3, 4) as u8, 5)
        }
        """,
        """
        fn sub(b: u16, a: u8) -> u16 { a as u16 - b }

        fn f() -> u16 {
            sub(2, 1) + sub(5, sub(4, 3) as u8)
        }
        """,
    ) { it.order(1, 0) }

    fun `test from a call, a parameter is taken away`() = change(
        """
        fn sub(a: u8, unused: bool, b: u8) -> u8 { a - b }

        fn f() -> u8 {
            s<caret>ub(1, true, 2)
        }
        """,
        """
        fn sub(a: u8, b: u8) -> u8 { a - b }

        fn f() -> u8 {
            sub(1, 2)
        }
        """,
    ) { it.order(0, 2) }

    fun `test a new parameter gets a value at each call, and its own name where the function calls itself`() = change(
        """
        fn co<caret>unt(n: u32) -> u32 {
            if n == 0 { 0 } else { count(n - 1) + 1 }
        }

        fn f() -> u32 { count(3) }
        """,
        """
        fn count(n: u32, step: u32) -> u32 {
            if n == 0 { 0 } else { count(n - 1, step) + 1 }
        }

        fn f() -> u32 { count(3, 1) }
        """,
    ) { it.with(RattleParameterChange(-1, "step", "u32", "1")) }

    fun `test a name, a type and what it returns`() = change(
        """
        struct Point { x: u8 }

        fn ma<caret>ke(x: u8, scale: u8) -> Point {
            let y = x * scale;
            Point { x }
        }

        fn f() -> Point { make(1, 2) }
        """,
        """
        struct Point { x: u8 }

        fn build(start: u16, scale: u8) -> Option<Point> {
            let y = start * scale;
            Point { x: start }
        }

        fn f() -> Option<Point> { build(1, 2) }
        """.replace("fn f() -> Option<Point>", "fn f() -> Point"),
    ) { RattleSignature("build", it.renamed(0, "start", "u16").parameters, "Option<Point>") }

    fun `test a return type is added and taken away`() {
        change("fn i<caret>t(a: u8) { }\nfn f() { it(1); }", "fn it(a: u8) -> u8 { }\nfn f() { it(1); }") { RattleSignature(it.name, it.parameters, "u8") }
        change("fn i<caret>t(a: u8) -> u8 { a }\nfn f() { it(1); }", "fn it(a: u8) { a }\nfn f() { it(1); }") { RattleSignature(it.name, it.parameters, "") }
    }

    fun `test a method keeps self, by a dot and by a path`() = change(
        """
        struct Meter { value: u16 }

        impl Meter {
            fn sc<caret>ale(&self, by: u16, plus: u16) -> u16 { self.value * by + plus }
        }

        fn f(m: Meter) -> u16 {
            m.scale(2, 1) + Meter::scale(&m, 3, 4)
        }
        """,
        """
        struct Meter { value: u16 }

        impl Meter {
            fn scale(&self, plus: u16, by: u16) -> u16 { self.value * by + plus }
        }

        fn f(m: Meter) -> u16 {
            m.scale(1, 2) + Meter::scale(&m, 4, 3)
        }
        """,
    ) { it.order(1, 0) }

    fun `test a trait's method changes with those of its impls`() = change(
        """
        trait Shape {
            fn area(&self, scale: u32, unit: u32) -> u32;
        }

        struct Square { side: u32 }

        impl Shape for Square {
            fn ar<caret>ea(&self, scale: u32, unit: u32) -> u32 { self.side * self.side * scale / unit }
        }

        struct Dot;

        impl Shape for Dot {
            fn area(&self, s: u32, u: u32) -> u32 { s - s + u - u }
        }

        fn f(a: Square, b: Dot) -> u32 { a.area(2, 1) + b.area(3, 1) }
        """,
        """
        trait Shape {
            fn area(&self, unit: u32, factor: u32) -> u32;
        }

        struct Square { side: u32 }

        impl Shape for Square {
            fn area(&self, unit: u32, factor: u32) -> u32 { self.side * self.side * factor / unit }
        }

        struct Dot;

        impl Shape for Dot {
            fn area(&self, u: u32, s: u32) -> u32 { s - s + u - u }
        }

        fn f(a: Square, b: Dot) -> u32 { a.area(1, 2) + b.area(1, 3) }
        """,
    ) { it.renamed(0, "factor").order(1, 0) }

    fun `test a list on lines stays on lines, with its comments`() = change(
        """
        fn s<caret>ub(
            // what is taken from
            a: u8,
            b: u8, // what is taken
        ) -> u8 { a - b }

        fn f() -> u8 {
            sub(
                1,
                2,
            )
        }
        """,
        """
        fn sub(
            b: u8, // what is taken
            // what is taken from
            a: u8,
        ) -> u8 { a - b }

        fn f() -> u8 {
            sub(
                2,
                1,
            )
        }
        """,
    ) { it.order(1, 0) }

    fun `test a name in a clause follows`() = change(
        """
        fn ha<caret>lf(n: u8) -> u8
            requires { n < 200 }
        { n / 2 }
        """,
        """
        fn half(value: u8) -> u8
            requires { value < 200 }
        { value / 2 }
        """,
    ) { it.renamed(0, "value") }

    fun `test no parameter is taken away while it is used`() = refused(
        "fn s<caret>ub(a: u8, b: u8) -> u8 { a - b }",
        "The parameter 'b' is still used in 'sub'",
    ) { it.order(0) }

    fun `test no new parameter without a value for the callers`() = refused(
        "fn i<caret>t(a: u8) -> u8 { a }\nfn f() -> u8 { it(1) }",
        "the new parameter 'b' has no value for its callers",
    ) { it.with(RattleParameterChange(-1, "b", "u8")) }

    fun `test no order is changed under a use as a value`() = refused(
        "fn i<caret>t(a: u8, b: u8) -> u8 { a - b }\nfn f() { let g = it; }",
        "'it' is used without being called",
    ) { it.order(1, 0) }

    fun `test no name that the function already uses`() = refused(
        "fn i<caret>t(a: u8) -> u8 { let b = a; b }",
        "'b' is a name that 'it' already uses",
    ) { it.renamed(0, "b") }

    fun `test what is no signature`() {
        refused("fn i<caret>t(a: u8) {}", "'1x' is no name for a parameter") { it.renamed(0, "1x") }
        refused("fn i<caret>t(a: u8) {}", "'u8,' is no type") { it.renamed(0, "a", "u8,") }
        refused("fn i<caret>t(a: u8, b: u8) {}", "Two parameters are named 'a'") { it.renamed(1, "a") }
        refused("fn i<caret>t(a: u8) {}", "'1, 2' is no value") { it.with(RattleParameterChange(-1, "b", "u8", "1, 2")) }
        refused("fn i<caret>t(a: u8) {}", "'a b' is no name for a function") { RattleSignature("a b", it.parameters, it.returnType) }
    }

    fun `test a value used as a name goes on being one when only the name changes`() = change(
        "fn i<caret>t(a: u8) -> u8 { a }\nfn f() { let g = it; }",
        "fn other(a: u8) -> u8 { a }\nfn f() { let g = other; }",
    ) { RattleSignature("other", it.parameters, it.returnType) }
}
