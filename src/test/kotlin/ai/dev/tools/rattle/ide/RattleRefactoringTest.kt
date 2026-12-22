package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.refactoring.RattleExtractFunctionHandler
import ai.dev.tools.rattle.ide.refactoring.RattleInlineVariableHandler
import ai.dev.tools.rattle.ide.refactoring.RattleIntroduceConstantHandler
import ai.dev.tools.rattle.ide.refactoring.RattleIntroduceParameterHandler
import ai.dev.tools.rattle.ide.refactoring.RattleIntroduceVariableHandler
import ai.dev.tools.rattle.psi.RtBindingPat
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.RefactoringActionHandler
import com.intellij.refactoring.util.CommonRefactoringUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RattleRefactoringTest : BasePlatformTestCase() {
    private fun run(handler: RefactoringActionHandler, before: String, after: String) {
        myFixture.configureByText("lib.rt", before.trimIndent())
        handler.invoke(project, myFixture.editor, myFixture.file, DataContext.EMPTY_CONTEXT)
        myFixture.checkResult(after.trimIndent())
    }

    private fun refused(handler: RefactoringActionHandler, text: String, message: String) {
        myFixture.configureByText("lib.rt", text.trimIndent())
        val before = myFixture.file.text
        try {
            handler.invoke(project, myFixture.editor, myFixture.file, DataContext.EMPTY_CONTEXT)
            fail("it went through:\n" + myFixture.file.text)
        } catch (refusal: CommonRefactoringUtil.RefactoringErrorHintException) {
            assertTrue(refusal.message, message in refusal.message.orEmpty())
        }
        assertEquals(before, myFixture.file.text)
    }

    // Introduce Variable

    private fun variable(before: String, after: String) = run(RattleIntroduceVariableHandler(), before, after)

    private fun noVariable(text: String, message: String) = refused(RattleIntroduceVariableHandler(), text, message)

    fun `test a variable for a selected expression`() = variable(
        """
        fn f(a: u8, b: u8) -> u8 {
            g(<selection>a + b</selection>)
        }
        """,
        """
        fn f(a: u8, b: u8) -> u8 {
            let value = a + b;
            g(value)
        }
        """,
    )

    fun `test a variable is named after the method`() = variable(
        """
        fn f(items: &Vec<u8>) {
            show(<selection>items.len()</selection>);
        }
        """,
        """
        fn f(items: &Vec<u8>) {
            let len = items.len();
            show(len);
        }
        """,
    )

    fun `test a variable takes every occurrence`() = variable(
        """
        fn f(items: &Vec<u8>) {
            let len = 0;
            if <selection>items.len()</selection> > 2 {
                show(items.len());
            }
            show(items . len());
        }
        """,
        """
        fn f(items: &Vec<u8>) {
            let len = 0;
            let len2 = items.len();
            if len2 > 2 {
                show(len2);
            }
            show(len2);
        }
        """,
    )

    fun `test a variable goes before the first occurrence`() = variable(
        """
        fn f(a: u8) {
            show(a * 2);
            show(<selection>a * 2</selection>);
        }
        """,
        """
        fn f(a: u8) {
            let value = a * 2;
            show(value);
            show(value);
        }
        """,
    )

    fun `test an occurrence in a loop of its own is left`() = variable(
        """
        fn f(items: &mut Vec<u8>) {
            show(<selection>items.len()</selection>);
            while items.len() > 2 { items.pop(); }
            for i in 0..3 { show(items.len()); }
        }
        """,
        """
        fn f(items: &mut Vec<u8>) {
            let len = items.len();
            show(len);
            while items.len() > 2 { items.pop(); }
            for i in 0..3 { show(items.len()); }
        }
        """,
    )

    fun `test a statement becomes the declaration`() = variable(
        """
        fn f() {
            <selection>make_ticket()</selection>;
        }
        """,
        """
        fn f() {
            let ticket = make_ticket();
        }
        """,
    )

    fun `test a variable in a nested block stays there`() = variable(
        """
        fn f(a: u8) {
            if a > 1 {
                show(<selection>a - 1</selection>);
            }
        }
        """,
        """
        fn f(a: u8) {
            if a > 1 {
                let value = a - 1;
                show(value);
            }
        }
        """,
    )

    fun `test the expression at the caret`() = variable(
        """
        fn f(a: u8) {
            show(<caret>a);
        }
        """,
        """
        fn f(a: u8) {
            let a2 = a;
            show(a2);
        }
        """,
    )

    fun `test no variable out of a loop's condition`() = noVariable(
        "fn f(items: &Vec<u8>) {\n    let mut i = 0;\n    while i < <selection>items.len()</selection> { i += 1; }\n}",
        "A loop computes its condition at each turn",
    )

    fun `test no variable out of a match arm`() = noVariable(
        "fn f(a: Option<u8>) -> u8 {\n    match a { Some(n) => <selection>n + 1</selection>, None => 0 }\n}",
        "add braces to the arm first",
    )

    fun `test no variable before what it reads is declared`() = noVariable(
        "fn f(a: Option<u8>) {\n    if let Some(n) = a && <selection>n > 1</selection> {}\n}",
        "uses 'n', which is declared later",
    )

    fun `test no variable for what is assigned to`() = noVariable("fn f(mut a: u8) {\n    <selection>a</selection> = 2;\n}", "This is assigned to")

    fun `test no variable for half an expression`() = noVariable("fn f(a: u8) {\n    show(a <selection>+ 1</selection>);\n}", "The selection is no expression")

    // Introduce Constant

    private fun constant(before: String, after: String) = run(RattleIntroduceConstantHandler(), before, after)

    private fun noConstant(text: String, message: String) = refused(RattleIntroduceConstantHandler(), text, message)

    fun `test a constant for a number with a suffix`() = constant(
        """
        /// Waits.
        fn wait() {
            sleep(<selection>60u32 * 60</selection>);
        }
        """,
        """
        const VALUE: u32 = 60u32 * 60;

        /// Waits.
        fn wait() {
            sleep(VALUE);
        }
        """,
    )

    fun `test a constant has the type of its place`() = constant(
        """
        fn sleep(seconds: u64) {}

        fn wait() {
            let limit: u16 = 5;
            sleep(<selection>3600</selection>);
            sleep(3600);
        }
        """,
        """
        fn sleep(seconds: u64) {}

        const VALUE: u64 = 3600;

        fn wait() {
            let limit: u16 = 5;
            sleep(VALUE);
            sleep(VALUE);
        }
        """,
    )

    fun `test a constant for a text`() = constant(
        """
        impl Greeter {
            fn greet(&self) {
                say(<selection>"hello"</selection>);
            }
        }
        """,
        """
        const TEXT: &str = "hello";

        impl Greeter {
            fn greet(&self) {
                say(TEXT);
            }
        }
        """,
    )

    fun `test a constant of other constants`() = constant(
        """
        const SIZE: usize = 4;

        fn f() -> usize {
            <selection>SIZE * 2</selection>
        }
        """,
        """
        const SIZE: usize = 4;

        const VALUE: usize = SIZE * 2;

        fn f() -> usize {
            VALUE
        }
        """,
    )

    fun `test a constant takes the occurrences above it`() = constant(
        """
        fn first() -> u32 { 3600u32 }

        fn second() -> u32 { <selection>3600u32</selection> }
        """,
        """
        fn first() -> u32 { VALUE }

        const VALUE: u32 = 3600u32;

        fn second() -> u32 { VALUE }
        """,
    )

    fun `test no constant of a variable`() = noConstant("fn f(a: u8) -> u8 {\n    <selection>a + 1</selection>\n}", "uses 'a', which no constant can see")

    fun `test no constant of a number with no type`() =
        noConstant("fn f() {\n    let n = <selection>60 * 60</selection>;\n}", "give it a suffix")

    // Introduce Parameter

    private fun parameter(before: String, after: String) = run(RattleIntroduceParameterHandler(), before, after)

    private fun noParameter(text: String, message: String) = refused(RattleIntroduceParameterHandler(), text, message)

    fun `test a parameter that each call passes`() = parameter(
        """
        fn wait(times: u8) {
            sleep(<selection>60u32</selection>);
            if times > 0 { wait(times - 1); }
        }

        fn main() {
            wait(2);
            wait(
                3,
            );
        }
        """,
        """
        fn wait(times: u8, value: u32) {
            sleep(value);
            if times > 0 { wait(times - 1, value); }
        }

        fn main() {
            wait(2, 60u32);
            wait(
                3,
                60u32,
            );
        }
        """,
    )

    fun `test a parameter of a function that had none`() = parameter(
        """
        fn limit() -> usize { <selection>SIZE * 2</selection> }
        const SIZE: usize = 4;
        fn main() { limit(); }
        """,
        """
        fn limit(value: usize) -> usize { value }
        const SIZE: usize = 4;
        fn main() { limit(SIZE * 2); }
        """,
    )

    fun `test a parameter of a method`() = parameter(
        """
        struct Clock;
        impl Clock {
            fn wait(&self) { sleep(<selection>60u32</selection>); }
        }
        fn main(clock: Clock) {
            clock.wait();
            Clock::wait(&clock);
        }
        """,
        """
        struct Clock;
        impl Clock {
            fn wait(&self, value: u32) { sleep(value); }
        }
        fn main(clock: Clock) {
            clock.wait(60u32);
            Clock::wait(&clock, 60u32);
        }
        """,
    )

    fun `test no parameter of what the caller can't see`() =
        noParameter("fn f(a: u8) -> u8 {\n    <selection>a + 1</selection>\n}", "uses 'a', which no caller can see")

    fun `test no parameter for a trait's method`() = noParameter(
        "trait Waits { fn wait(&self); }\nstruct Clock;\nimpl Waits for Clock {\n    fn wait(&self) { sleep(<selection>60u32</selection>); }\n}",
        "A trait sets the parameters of 'wait'",
    )

    fun `test no parameter for a function that is passed on`() = noParameter(
        "fn wait() { sleep(<selection>60u32</selection>); }\nfn main() { run(wait); }",
        "is used without being called",
    )

    // Extract Function

    private fun extract(before: String, after: String) = run(RattleExtractFunctionHandler(), before, after)

    private fun noExtract(text: String, message: String) = refused(RattleExtractFunctionHandler(), text, message)

    fun `test extract an expression`() = extract(
        """
        fn area(width: u32, height: u32) -> u32 {
            let doubled = <selection>width * height</selection> * 2;
            doubled
        }
        """,
        """
        fn area(width: u32, height: u32) -> u32 {
            let doubled = extracted(width, height) * 2;
            doubled
        }

        fn extracted(width: u32, height: u32) -> u32 {
            width * height
        }
        """,
    )

    fun `test extract statements that give a variable`() = extract(
        """
        fn total(a: u32, b: u32) -> u32 {
            <selection>let sum = a + b;
            let mut twice = sum * 2;</selection>
            twice += 1;
            twice
        }
        """,
        """
        fn total(a: u32, b: u32) -> u32 {
            let mut twice = extracted(a, b);
            twice += 1;
            twice
        }

        fn extracted(a: u32, b: u32) -> u32 {
            let sum = a + b;
            let mut twice = sum * 2;
            twice
        }
        """,
    )

    fun `test extract statements that give two variables`() = extract(
        """
        fn total(a: u32) -> u32 {
            <selection>let low = a / 2;
            let high: u64 = 7;</selection>
            show(high);
            low
        }
        """,
        """
        fn total(a: u32) -> u32 {
            let (low, high) = extracted(a);
            show(high);
            low
        }

        fn extracted(a: u32) -> (u32, u64) {
            let low = a / 2;
            let high: u64 = 7;
            (low, high)
        }
        """,
    )

    fun `test extract statements that give nothing`() = extract(
        """
        fn report(count: u32) {
            if count > 0 {
                <selection>show(count);
                show(count + 1);</selection>
            }
        }
        """,
        """
        fn report(count: u32) {
            if count > 0 {
                extracted(count);
            }
        }

        fn extracted(count: u32) {
            show(count);
            show(count + 1);
        }
        """,
    )

    fun `test extract the end of a function`() = extract(
        """
        fn total(a: u32) -> u32 {
            let b = a + 1;
            <selection>let c = b * 2;
            c + a</selection>
        }
        """,
        """
        fn total(a: u32) -> u32 {
            let b = a + 1;
            extracted(b, a)
        }

        fn extracted(b: u32, a: u32) -> u32 {
            let c = b * 2;
            c + a
        }
        """,
    )

    fun `test extract a method that reads self`() = extract(
        """
        struct Tally { count: u32 }
        impl Tally {
            fn report(&mut self, extra: u32) -> u32 {
                <selection>self.count + extra</selection>
            }
        }
        """,
        """
        struct Tally { count: u32 }
        impl Tally {
            fn report(&mut self, extra: u32) -> u32 {
                self.extracted(extra)
            }

            fn extracted(&self, extra: u32) -> u32 {
                self.count + extra
            }
        }
        """,
    )

    fun `test extract a method that changes self`() = extract(
        """
        struct Tally { count: u32 }
        impl Tally {
            fn add(&mut self, extra: u32) {
                <selection>self.count += extra;</selection>
            }
        }
        """,
        """
        struct Tally { count: u32 }
        impl Tally {
            fn add(&mut self, extra: u32) {
                self.extracted(extra);
            }

            fn extracted(&mut self, extra: u32) {
                self.count += extra;
            }
        }
        """,
    )

    fun `test extract in an impl without self`() = extract(
        """
        struct Tally;
        impl Tally {
            fn twice(n: u32) -> u32 {
                <selection>n * 2</selection>
            }
        }
        """,
        """
        struct Tally;
        impl Tally {
            fn twice(n: u32) -> u32 {
                Self::extracted(n)
            }

            fn extracted(n: u32) -> u32 {
                n * 2
            }
        }
        """,
    )

    fun `test extract from an impl of a trait goes after it`() = extract(
        """
        struct Tally;
        impl Doubles for Tally {
            fn twice(n: u32) -> u32 {
                <selection>n * 2</selection>
            }
        }
        """,
        """
        struct Tally;
        impl Doubles for Tally {
            fn twice(n: u32) -> u32 {
                extracted(n)
            }
        }

        fn extracted(n: u32) -> u32 {
            n * 2
        }
        """,
    )

    fun `test a value that is needed later is lent`() = extract(
        """
        struct Tally { count: u32 }
        impl Tally { fn bump(&mut self) {} fn get(&self) -> u32 { self.count } }
        fn run(mut tally: Tally, seen: Tally) -> u32 {
            <selection>tally.bump();
            show(&seen);
            let now = seen.get();</selection>
            finish(tally, seen);
            now
        }
        """,
        """
        struct Tally { count: u32 }
        impl Tally { fn bump(&mut self) {} fn get(&self) -> u32 { self.count } }
        fn run(mut tally: Tally, seen: Tally) -> u32 {
            let now = extracted(&mut tally, &seen);
            finish(tally, seen);
            now
        }

        fn extracted(tally: &mut Tally, seen: &Tally) -> u32 {
            tally.bump();
            show(seen);
            let now = seen.get();
            now
        }
        """,
    )

    fun `test a value that is not needed later is moved`() = extract(
        """
        struct Tally { count: u32 }
        fn run(tally: Tally) {
            <selection>finish(tally);</selection>
        }
        """,
        """
        struct Tally { count: u32 }
        fn run(tally: Tally) {
            extracted(tally);
        }

        fn extracted(tally: Tally) {
            finish(tally);
        }
        """,
    )

    fun `test no extract of a value that is moved and needed later`() = noExtract(
        "struct Tally { count: u32 }\nfn run(tally: Tally) {\n    <selection>show(tally);</selection>\n    finish(tally);\n}",
        "'tally' is used after the code, so it can only be lent",
    )

    fun `test no extract of a counter that is changed and needed later`() = noExtract(
        "fn run() -> u32 {\n    let mut count: u32 = 0;\n    <selection>count += 1;</selection>\n    count\n}",
        "'count' is changed by the code and used after it",
    )

    fun `test no extract of code that returns`() = noExtract(
        "fn run(a: u32) -> u32 {\n    <selection>if a > 1 { return 0; }</selection>\n    a\n}",
        "The code returns from 'run'",
    )

    fun `test no extract of code that leaves a loop`() = noExtract(
        "fn run(a: u32) {\n    loop {\n        <selection>if a > 1 { break; }</selection>\n    }\n}",
        "The code leaves a loop that is outside it",
    )

    fun `test a loop inside the code may be left`() = extract(
        """
        fn run(a: u32) {
            <selection>loop { if a > 1 { break; } }</selection>
        }
        """,
        """
        fn run(a: u32) {
            extracted(a)
        }

        fn extracted(a: u32) {
            loop { if a > 1 { break; } }
        }
        """,
    )

    fun `test no extract with a question mark`() = noExtract(
        "fn run(a: Option<u32>) -> Option<u32> {\n    let b = <selection>a? + 1</selection>;\n    Some(b)\n}",
        "The code uses '?'",
    )

    fun `test no extract of a variable with no known type`() = noExtract(
        "fn run() {\n    let n = make();\n    <selection>show(n);</selection>\n}",
        "The type of 'n' is not known",
    )

    fun `test no extract with the function's generic parameter`() = noExtract(
        "fn run<T>(item: T) {\n    <selection>show(item);</selection>\n}",
        "names a generic parameter of 'run'",
    )

    fun `test no extract of half a statement`() = noExtract(
        "fn run(a: u32) {\n    let b = a;<selection>\n    show(b); show</selection>(a);\n}",
        "Select one expression, or whole statements of one block",
    )

    // Inline Variable

    private fun inline(before: String, after: String, name: String = "it") {
        myFixture.configureByText("lib.rt", before.trimIndent())
        val variable = PsiTreeUtil.findChildrenOfType(myFixture.file, RtBindingPat::class.java).first { it.name == name }
        RattleInlineVariableHandler().inlineElement(project, myFixture.editor, variable)
        myFixture.checkResult(after.trimIndent())
    }

    private fun noInline(text: String, message: String, name: String = "it") {
        myFixture.configureByText("lib.rt", text.trimIndent())
        val variable = PsiTreeUtil.findChildrenOfType(myFixture.file, RtBindingPat::class.java).first { it.name == name }
        assertTrue(RattleInlineVariableHandler().canInlineElement(variable))
        try {
            RattleInlineVariableHandler().inlineElement(project, myFixture.editor, variable)
            fail("it went through:\n" + myFixture.file.text)
        } catch (refusal: CommonRefactoringUtil.RefactoringErrorHintException) {
            assertTrue(refusal.message, message in refusal.message.orEmpty())
        }
    }

    fun `test inline a variable`() = inline(
        """
        fn f(a: u8) {
            let it = a.wrapping_add(1);
            show(it);
            show(it);
        }
        """,
        """
        fn f(a: u8) {
            show(a.wrapping_add(1));
            show(a.wrapping_add(1));
        }
        """,
    )

    fun `test inline keeps the value together`() = inline(
        """
        fn f(a: u8) -> u8 {
            let it = a + 1;
            let twice = it * 2;
            show(it);
            it.max(twice)
        }
        """,
        """
        fn f(a: u8) -> u8 {
            let twice = (a + 1) * 2;
            show(a + 1);
            (a + 1).max(twice)
        }
        """,
    )

    fun `test no inline of what is never used`() = noInline("fn f() {\n    let it = 1;\n}", "'it' is never used")

    fun `test no inline of what is changed`() = noInline("fn f() {\n    let mut it = 1;\n    it += 1;\n}", "'it' is changed after it is declared")

    fun `test no inline where the value's names mean something else`() = noInline(
        "fn f(a: u8) {\n    let it = a + 1;\n    let a = 5u8;\n    show(it, a);\n}",
        "The value uses 'a', which is another variable where 'it' is used",
    )

    fun `test no inline into a text`() = noInline(
        "fn f(a: u8) {\n    let it = a + 1;\n    println!(\"{it}\");\n}",
        "is never used",
    )

    fun `test a parameter is not inlined`() {
        myFixture.configureByText("lib.rt", "fn f(it: u8) {}")
        val variable = PsiTreeUtil.findChildrenOfType(myFixture.file, RtBindingPat::class.java).first()
        assertFalse(RattleInlineVariableHandler().canInlineElement(variable))
    }
}
