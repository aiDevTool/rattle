package ai.dev.tools.rattle.ide

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Typing, Backspace, Enter in a doc comment and Complete Statement. */
class RattleTypingTest : BasePlatformTestCase() {
    private fun type(typed: String, before: String, after: String, name: String = "lib.rt") {
        myFixture.configureByText(name, before)
        myFixture.type(typed)
        myFixture.checkResult(after)
    }

    private fun clause(text: String) = "fn half(n: u8) -> u8\n    ensures {$text}\n{\n    n / 2\n}\n"

    private fun body(text: String) = "fn f() {\n$text\n}\n"

    // Brackets in a clause

    fun `test a bracket in a clause gets its pair`() = type("(", clause(" result ≡ <caret> "), clause(" result ≡ (<caret>) "))

    fun `test a square bracket in a clause gets its pair`() = type("[", clause(" result ≡ <caret> "), clause(" result ≡ [<caret>] "))

    fun `test a brace in a clause gets its pair`() = type("{", clause(" f <caret> "), clause(" f {<caret>} "))

    fun `test an instance bracket in a clause gets its pair`() = type("⦃", clause(" f <caret> "), clause(" f ⦃<caret>⦄ "))

    fun `test a bracket in an empty clause gets its pair`() = type("(", clause("<caret>"), clause("(<caret>)"))

    fun `test a bracket at a clause's end gets its pair`() = type("(", clause(" f <caret>"), clause(" f (<caret>)"))

    fun `test a bracket before a name in a clause stays alone`() = type("(", clause(" f <caret>x "), clause(" f (<caret>x "))

    fun `test brackets nest in a clause`() = type("((", clause(" f <caret> "), clause(" f ((<caret>)) "))

    fun `test a closing bracket in a clause is typed over`() = type(")", clause(" f (x<caret>) "), clause(" f (x)<caret> "))

    fun `test a pair typed whole in a clause`() = type("(x)", clause(" f <caret> "), clause(" f (x)<caret> "))

    fun `test a closing square bracket in a clause is typed over`() = type("]", clause(" f [x<caret>] "), clause(" f [x]<caret> "))

    fun `test a closing instance bracket in a clause is typed over`() = type("⦄", clause(" f ⦃x<caret>⦄ "), clause(" f ⦃x⦄<caret> "))

    fun `test a closing bracket that is missing in a clause is written`() = type(")", clause(" f ((x<caret>) "), clause(" f ((x)<caret>) "))

    fun `test a probe in a clause`() = type("{!", clause(" f <caret> "), clause(" f {! <caret> !} "))

    fun `test backspace takes an empty pair in a clause`() = type("\b", clause(" f (<caret>) "), clause(" f <caret> "))

    fun `test backspace takes an empty pair of instance brackets in a clause`() = type("\b", clause(" f ⦃<caret>⦄ "), clause(" f <caret> "))

    fun `test backspace leaves a pair that holds something`() = type("\b", clause(" f (<caret>x) "), clause(" f <caret>x) "))

    fun `test backspace takes a letter`() = type("\b", clause(" fx<caret> "), clause(" f<caret> "))

    // Brackets in AnTT

    fun `test an instance bracket in AnTT gets its pair`() = type("⦃", "pub f : <caret>\n", "pub f : ⦃<caret>⦄\n", "Lib.antt")

    fun `test a closing instance bracket in AnTT is typed over`() = type("⦄", "pub f : ⦃x : A<caret>⦄ → B\n", "pub f : ⦃x : A⦄<caret> → B\n", "Lib.antt")

    fun `test backspace takes an empty pair of instance brackets in AnTT`() = type("\b", "pub f : ⦃<caret>⦄\n", "pub f : <caret>\n", "Lib.antt")

    fun `test no pair in a comment of AnTT`() = type("⦃", "-- see <caret>\n", "-- see ⦃<caret>\n", "Lib.antt")

    // Types

    fun `test type arguments get their pair`() = type("<", body("    let v: Vec<caret> = make();"), body("    let v: Vec<<caret>> = make();"))

    fun `test type arguments are closed by typing`() = type("<u8>", body("    let v: Vec<caret> = make();"), body("    let v: Vec<u8><caret> = make();"))

    fun `test a function's type parameters get their pair`() = type("<", "fn take<caret>() {}\n", "fn take<<caret>>() {}\n")

    fun `test an impl's type parameters get their pair`() = type("<", "impl<caret> Pause {}\n", "impl<<caret>> Pause {}\n")

    fun `test a turbofish gets its pair`() = type("<", body("    let n = parse::<caret>();"), body("    let n = parse::<<caret>>();"))

    fun `test a comparison gets no pair`() = type("<", body("    let n = a <caret>"), body("    let n = a <<caret>"))

    fun `test a comparison right after a variable gets no pair`() = type("<", body("    let n = a<caret>;"), body("    let n = a<<caret>;"))

    fun `test a less-than in a clause gets no pair`() = type("<", clause(" Result<caret> "), clause(" Result<<caret> "))

    fun `test no pair in a string`() = type("<", body("    let s = \"Vec<caret>\";"), body("    let s = \"Vec<<caret>\";"))

    fun `test an arrow is not typed over a closing angle`() = type("->", "fn f<T>(x: Vec<T<caret>>) {}\n", "fn f<T>(x: Vec<T-><caret>>) {}\n")

    fun `test backspace takes an empty pair of angles`() = type("\b", body("    let v: Vec<<caret>> = make();"), body("    let v: Vec<caret> = make();"))

    fun `test backspace leaves a shift`() = type("\b", body("    let v = a <<caret>> b;"), body("    let v = a <caret>> b;"))

    // Enter in a doc comment

    fun `test Enter at the end of a doc comment goes on with it`() =
        type("\n", "/// The half.<caret>\nfn half() {}\n", "/// The half.\n/// <caret>\nfn half() {}\n")

    fun `test Enter inside a doc comment splits it`() =
        type("\n", "/// The half<caret> of it.\nfn half() {}\n", "/// The half\n/// <caret>of it.\nfn half() {}\n")

    fun `test Enter in an inner doc comment`() = type("\n", "//! The crate.<caret>\n", "//! The crate.\n//! <caret>\n")

    fun `test Enter in an indented doc comment`() = type(
        "\n",
        "impl Pause {\n    /// Ends it.<caret>\n    fn end(&self) {}\n}\n",
        "impl Pause {\n    /// Ends it.\n    /// <caret>\n    fn end(&self) {}\n}\n",
    )

    fun `test Enter before a doc comment moves it down`() =
        type("\n", "<caret>/// The half.\nfn half() {}\n", "\n<caret>/// The half.\nfn half() {}\n")

    fun `test Enter after a plain comment starts a plain line`() =
        type("\n", body("    // done<caret>"), body("    // done\n    <caret>"))

    // Complete Statement

    private fun complete(before: String, after: String) {
        myFixture.configureByText("lib.rt", before)
        myFixture.performEditorAction(IdeActions.ACTION_EDITOR_COMPLETE_STATEMENT)
        myFixture.checkResult(after)
    }

    fun `test a let gets its semicolon`() = complete(body("    let n = <caret>4"), body("    let n = 4;<caret>"))

    fun `test a call gets its bracket and semicolon`() = complete(body("    send(first, second<caret>"), body("    send(first, second);<caret>"))

    fun `test nested calls get their brackets`() = complete(body("    send(first, pair(a, b[0<caret>"), body("    send(first, pair(a, b[0]));<caret>"))

    fun `test a bracket goes before the semicolon that is there`() = complete(body("    send(first<caret>;"), body("    send(first);<caret>"))

    fun `test an if gets its braces`() = complete(body("    if ready<caret>"), body("    if ready {\n        <caret>\n    }"))

    fun `test an if with a call gets its bracket and braces`() =
        complete(body("    if list.contains(x<caret>"), body("    if list.contains(x) {\n        <caret>\n    }"))

    fun `test a while gets its braces`() = complete(body("    while n > 0<caret>"), body("    while n > 0 {\n        <caret>\n    }"))

    fun `test a for gets its braces`() = complete(body("    for x in list<caret>"), body("    for x in list {\n        <caret>\n    }"))

    fun `test a match gets its braces`() = complete(body("    match sha<caret>pe"), body("    match shape {\n        <caret>\n    }"))

    fun `test a loop gets its braces`() = complete(body("    loop<caret>"), body("    loop {\n        <caret>\n    }"))

    fun `test an else gets its braces`() = complete(body("    if a {\n    } else<caret>"), body("    if a {\n    } else {\n        <caret>\n    }"))

    fun `test a function gets its braces`() = complete("pub fn half(n: u8) -> u8<caret>\n", "pub fn half(n: u8) -> u8 {\n    <caret>\n}\n")

    fun `test a function with an open list gets its bracket and braces`() = complete("fn half(n: u8<caret>\n", "fn half(n: u8) {\n    <caret>\n}\n")

    fun `test a function of a trait gets its semicolon`() =
        complete("trait Sized {\n    fn size(&self) -> u8<caret>\n}\n", "trait Sized {\n    fn size(&self) -> u8;<caret>\n}\n")

    fun `test an impl gets its braces`() = complete("impl Sized for Pause<caret>\n", "impl Sized for Pause {\n    <caret>\n}\n")

    fun `test a use gets its semicolon`() = complete("use core::mem<caret>\n", "use core::mem;<caret>\n")

    fun `test an arm gets its comma`() =
        complete(body("    match n {\n        0 => one(<caret>\n    }"), body("    match n {\n        0 => one(),<caret>\n    }"))

    fun `test a field gets its comma`() = complete("struct Pause {\n    is_over: bool<caret>\n}\n", "struct Pause {\n    is_over: bool,<caret>\n}\n")

    fun `test a field of a literal gets its comma`() =
        complete(body("    let r = Rect {\n        w: 1<caret>\n    };"), body("    let r = Rect {\n        w: 1,<caret>\n    };"))

    fun `test a statement gets its semicolon from the line's middle`() = complete(body("    se<caret>nd(first)"), body("    send(first);<caret>"))

    fun `test a statement that is whole starts a new line`() = complete(body("    send(first);<caret>"), body("    send(first);\n    <caret>"))
}
