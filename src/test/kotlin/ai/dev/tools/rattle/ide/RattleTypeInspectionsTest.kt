package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.inspections.RattleArgumentCountInspection
import ai.dev.tools.rattle.ide.inspections.RattleLinearValueInspection
import ai.dev.tools.rattle.ide.inspections.RattleUnknownFieldInspection
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RattleTypeInspectionsTest : BasePlatformTestCase() {
    private fun check(text: String) {
        myFixture.enableInspections(RattleArgumentCountInspection(), RattleUnknownFieldInspection(), RattleLinearValueInspection())
        myFixture.configureByText("lib.rt", text.trimIndent())
        myFixture.checkHighlighting(true, false, true)
    }

    // Arguments

    fun `test too few and too many arguments`() = check(
        """
        fn resize(width: u8, height: u8) {}
        fn one(n: u8) {}
        fn f() {
            resize(1, 2);
            resize<error descr="The function 'resize' takes 2 arguments, and 1 is given">(1)</error>;
            resize<error descr="The function 'resize' takes 2 arguments, and 3 are given">(1, 2, 3)</error>;
            one<error descr="The function 'one' takes 1 argument, and 0 are given">()</error>;
        }
        """,
    )

    fun `test a method's arguments`() = check(
        """
        struct Canvas;
        impl Canvas { fn line(&self, from: u8, to: u8) {} fn new() -> Canvas { Canvas } }
        fn f(c: Canvas) {
            c.line(1, 2);
            c.line<error descr="The method 'line' takes 2 arguments, and 1 is given">(1)</error>;
            Canvas::line(&c, 1, 2);
            Canvas::line<error descr="The function 'line' takes 3 arguments, and 2 are given">(1, 2)</error>;
            Canvas::new<error descr="The function 'new' takes 0 arguments, and 1 is given">(1)</error>;
        }
        """,
    )

    fun `test a tuple struct's and a variant's arguments`() = check(
        """
        struct Pair(u8, u8);
        enum Shape { Dot, Line(u8) }
        fn f() {
            Pair(1, 2);
            Pair<error descr="The struct 'Pair' takes 2 arguments, and 1 is given">(1)</error>;
            Shape::Line(1);
            Shape::Line<error descr="The variant 'Line' takes 1 argument, and 2 are given">(1, 2)</error>;
        }
        """,
    )

    fun `test nothing for what is unknown or open`() = check(
        """
        fn f(g: fn(u8), value: Unknown) {
            missing(1, 2);
            g(1, 2);
            value.method(1, 2, 3);
        }
        """,
    )

    // Fields

    fun `test an unknown field`() = check(
        """
        struct Point { x: u8 }
        struct Pair(u8, u8);
        fn f(p: Point, q: &Pair, t: (u8, bool)) {
            p.x;
            p.<error descr="The struct 'Point' has no field 'y'">y</error>;
            q.1;
            q.<error descr="The struct 'Pair' has no field '2'">2</error>;
            t.<error descr="The tuple '(u8, bool)' has no field '2'">2</error>;
        }
        """,
    )

    fun `test nothing for a field of an unknown or a generic value`() = check(
        """
        trait Named { }
        fn f<T: Named>(a: T, b: Unknown, c: &dyn Named) {
            a.x;
            b.x;
            c.x;
            make().x;
        }
        """,
    )

    fun `test a field through a dereference is known`() = check(
        """
        trait Deref { type Target; fn deref(&self) -> &Self::Target; }
        struct Inner { x: u8 }
        struct Outer;
        impl Deref for Outer { type Target = Inner; fn deref(&self) -> &Inner { loop {} } }
        fn f(o: Outer) {
            o.x;
            o.<error descr="The struct 'Inner' has no field 'y'">y</error>;
        }
        """,
    )

    // Linear values

    private fun linear(name: String, type: String) =
        "<warning descr=\"The value of '$name' is never used up: its type '$type' is linear, since it has no 'Drop'\">$name</warning>"

    fun `test a linear value that nothing uses`() = check(
        """
        struct Ticket { number: u8 }
        fn make() -> Ticket { Ticket { number: 1 } }
        fn f() {
            let ${linear("ticket", "Ticket")} = make();
            let ${linear("_kept", "Ticket")} = make();
        }
        fn g(${linear("given", "Ticket")}: Ticket) {}
        """,
    )

    fun `test nothing for a value that is used or dropped`() = check(
        """
        struct Ticket { number: u8 }
        #[derive(Drop)]
        struct Note { text: u8 }
        #[derive(Clone, Copy)]
        struct Mark;
        struct Lock;
        trait Drop { fn drop(&mut self); }
        impl Drop for Lock { fn drop(&mut self) {} }
        fn make() -> Ticket { Ticket { number: 1 } }
        fn take(ticket: Ticket) { let Ticket { number: _ } = ticket; }
        fn f(note: Note, mark: Mark, lock: Lock, borrowed: &Ticket) {
            let ticket = make();
            take(ticket);
            let Ticket { number } = make();
            let _ = make();
            let n = 1u8;
        }
        """,
    )
}
