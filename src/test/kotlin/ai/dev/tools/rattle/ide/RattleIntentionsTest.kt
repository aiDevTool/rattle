package ai.dev.tools.rattle.ide

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

class RattleIntentionsTest : BasePlatformTestCase() {
    private fun apply(name: String, before: String, after: String) {
        myFixture.configureByText("lib.rt", before)
        val action = myFixture.availableIntentions.firstOrNull { it.text == name }
            ?: error("no '$name' among ${myFixture.availableIntentions.map { it.text }}")
        myFixture.launchAction(action)
        myFixture.checkResult(after)
    }

    private fun none(name: String, text: String) {
        myFixture.configureByText("lib.rt", text)
        assertEmpty(myFixture.availableIntentions.filter { it.text.startsWith(name) }.map { it.text })
    }

    private fun body(text: String) = "fn f() {\n$text\n}\n"

    // Flip

    fun `test flip a sum`() = apply("Flip '+'", body("    let n = a <caret>+ b;"), body("    let n = b + a;"))

    fun `test flip with the caret after the sign`() = apply("Flip '*'", body("    let n = a *<caret> b;"), body("    let n = b * a;"))

    fun `test flip a comparison`() = apply("Flip '<' to '>'", body("    let n = a <caret>< b;"), body("    let n = b > a;"))

    fun `test flip at most`() = apply("Flip '<=' to '>='", body("    let n = a + 1 <caret><= b;"), body("    let n = b >= a + 1;"))

    fun `test flip equality`() = apply("Flip '=='", body("    let n = a.len() <caret>== 0;"), body("    let n = 0 == a.len();"))

    fun `test flip and`() = apply("Flip '&&'", body("    let n = a <caret>&& b;"), body("    let n = b && a;"))

    fun `test flip keeps what was on the left together`() =
        apply("Flip '+'", body("    let n = a - b <caret>+ c;"), body("    let n = c + (a - b);"))

    fun `test flip keeps a chain of one sign together`() =
        apply("Flip '+'", body("    let n = a + b <caret>+ c;"), body("    let n = c + (a + b);"))

    fun `test flip leaves a tighter side bare`() =
        apply("Flip '+'", body("    let n = a * b <caret>+ c;"), body("    let n = c + a * b;"))

    fun `test flip keeps a cast from reading as type arguments`() =
        apply("Flip '>' to '<'", body("    let n = a <caret>> b as usize;"), body("    let n = (b as usize) < a;"))

    fun `test no flip of a difference`() = none("Flip", body("    let n = a <caret>- b;"))

    fun `test no flip of an assignment`() = none("Flip", body("    n <caret>= b;"))

    fun `test no flip of a compound assignment`() = none("Flip", body("    n <caret>+= b;"))

    fun `test no flip on an operand`() = none("Flip", body("    let n = <caret>a + b;"))

    fun `test no flip with a let`() = none("Flip", body("    if let Some(x) = a <caret>&& b {}"))

    fun `test no flip of a shift`() = none("Flip", body("    let n = a <caret><< b;"))

    // Invert if

    fun `test invert an if`() = apply("Invert 'if'", body("    <caret>if ready { go() } else { wait() }"), body("    if !ready { wait() } else { go() }"))

    fun `test invert an if with a negation`() =
        apply("Invert 'if'", body("    i<caret>f !ready { go() } else { wait() }"), body("    if ready { wait() } else { go() }"))

    fun `test invert an if with an equality`() =
        apply("Invert 'if'", body("    <caret>if a == b { 1 } else { 2 };"), body("    if a != b { 2 } else { 1 };"))

    fun `test invert an if with an inequality`() =
        apply("Invert 'if'", body("    <caret>if a != b { 1 } else { 2 };"), body("    if a == b { 2 } else { 1 };"))

    fun `test invert an if with a comparison`() =
        apply("Invert 'if'", body("    <caret>if a < b { 1 } else { 2 };"), body("    if !(a < b) { 2 } else { 1 };"))

    fun `test invert an if with a bracketed negation`() =
        apply("Invert 'if'", body("    <caret>if !(a < b) { 1 } else { 2 };"), body("    if a < b { 2 } else { 1 };"))

    fun `test invert an if with a conjunction`() =
        apply("Invert 'if'", body("    <caret>if a && b { 1 } else { 2 };"), body("    if !(a && b) { 2 } else { 1 };"))

    fun `test invert an if with a call`() =
        apply("Invert 'if'", body("    <caret>if list.is_empty() { 1 } else { 2 };"), body("    if !list.is_empty() { 2 } else { 1 };"))

    fun `test invert an if with true`() =
        apply("Invert 'if'", body("    <caret>if true { 1 } else { 2 };"), body("    if false { 2 } else { 1 };"))

    fun `test invert an if of several lines`() = apply(
        "Invert 'if'",
        body("    <caret>if ready {\n        go();\n    } else {\n        wait();\n    }"),
        body("    if !ready {\n        wait();\n    } else {\n        go();\n    }"),
    )

    fun `test no inverting without an else`() = none("Invert", body("    <caret>if ready { go() }"))

    fun `test no inverting with an else if`() = none("Invert", body("    <caret>if a { 1 } else if b { 2 } else { 3 };"))

    fun `test no inverting an if let`() = none("Invert", body("    <caret>if let Some(x) = a { 1 } else { 2 };"))

    fun `test no inverting off the keyword`() = none("Invert", body("    if rea<caret>dy { go() } else { wait() }"))

    // De Morgan

    fun `test De Morgan on and`() =
        apply("Apply De Morgan's law to '&&'", body("    let n = a <caret>&& b;"), body("    let n = !(!a || !b);"))

    fun `test De Morgan on or`() =
        apply("Apply De Morgan's law to '||'", body("    let n = a <caret>|| b;"), body("    let n = !(!a && !b);"))

    fun `test De Morgan under a negation`() =
        apply("Apply De Morgan's law to '&&'", body("    let n = !(a <caret>&& b);"), body("    let n = !a || !b;"))

    fun `test De Morgan takes the whole chain`() =
        apply("Apply De Morgan's law to '&&'", body("    let n = a <caret>&& b && !c;"), body("    let n = !(!a || !b || c);"))

    fun `test De Morgan from the last sign of a chain`() =
        apply("Apply De Morgan's law to '||'", body("    let n = !(a || b <caret>|| c);"), body("    let n = !a && !b && !c;"))

    fun `test De Morgan with comparisons`() =
        apply("Apply De Morgan's law to '&&'", body("    let n = a == 1 <caret>&& b < 2;"), body("    let n = !(a != 1 || !(b < 2));"))

    fun `test De Morgan keeps a looser part together`() =
        apply("Apply De Morgan's law to '||'", body("    let n = a <caret>|| b && c;"), body("    let n = !(!a && !(b && c));"))

    fun `test De Morgan keeps the brackets of what was negated`() =
        apply("Apply De Morgan's law to '&&'", body("    let n = !(a || b) <caret>&& c;"), body("    let n = !((a || b) || !c);"))

    fun `test De Morgan keeps its result together beside another sign`() =
        apply("Apply De Morgan's law to '||'", body("    let n = !(a <caret>|| b) || c;"), body("    let n = (!a && !b) || c;"))

    fun `test no De Morgan with a let`() = none("Apply De Morgan", body("    if let Some(x) = a <caret>&& b {}"))

    fun `test no De Morgan on a bit sign`() = none("Apply De Morgan", body("    let n = a <caret>& b;"))

    // Braces of an arm

    private fun arms(text: String) = body("    match n {\n$text\n    }")

    fun `test add braces to an arm`() = apply(
        "Add braces to the arm",
        arms("        0 <caret>=> one(),\n        _ => n,"),
        arms("        0 => {\n            one()\n        }\n        _ => n,"),
    )

    fun `test add braces to the last arm without a comma`() = apply(
        "Add braces to the arm",
        arms("        0 => 1,\n        _ =><caret> n"),
        arms("        0 => 1,\n        _ => {\n            n\n        }"),
    )

    fun `test add braces to an arm with a guard`() = apply(
        "Add braces to the arm",
        arms("        x if x > 2 <caret>=> x - 2,\n        _ => n,"),
        arms("        x if x > 2 => {\n            x - 2\n        }\n        _ => n,"),
    )

    fun `test add braces to an arm of several lines`() = apply(
        "Add braces to the arm",
        arms("        0 <caret>=> first()\n            .second(),\n        _ => n,"),
        arms("        0 => {\n            first()\n                .second()\n        }\n        _ => n,"),
    )

    fun `test no braces to add to a block`() = none("Add braces", arms("        0 <caret>=> { 1 }\n        _ => n,"))

    fun `test remove braces from an arm`() = apply(
        "Remove braces from the arm",
        arms("        0 <caret>=> {\n            one()\n        }\n        _ => n,"),
        arms("        0 => one(),\n        _ => n,"),
    )

    fun `test remove braces on one line`() = apply(
        "Remove braces from the arm",
        arms("        0 <caret>=> { 1 }\n        _ => n,"),
        arms("        0 => 1,\n        _ => n,"),
    )

    fun `test remove braces before a comma`() = apply(
        "Remove braces from the arm",
        arms("        0 <caret>=> { 1 },\n        _ => n,"),
        arms("        0 => 1,\n        _ => n,"),
    )

    fun `test no braces to remove around statements`() = none("Remove braces", arms("        0 <caret>=> {\n            go();\n            1\n        }\n        _ => n,"))

    fun `test no braces to remove around a statement with a semicolon`() = none("Remove braces", arms("        0 <caret>=> { go(); }\n        _ => {}"))

    fun `test no braces to remove around a comment`() = none("Remove braces", arms("        0 <caret>=> {\n            // why\n            1\n        }\n        _ => n,"))

    fun `test no braces to remove from an unsafe block`() = none("Remove braces", arms("        0 <caret>=> unsafe { 1 }\n        _ => n,"))

    fun `test no braces to remove from an empty block`() = none("Remove braces", arms("        0 <caret>=> {}\n        _ => {}"))

    // if let and match

    fun `test an if let becomes a match`() = apply(
        "Replace 'if let' with 'match'",
        body("    <caret>if let Some(x) = find(n) {\n        take(x);\n    } else {\n        none();\n    }"),
        body("    match find(n) {\n        Some(x) => {\n            take(x);\n        }\n        _ => {\n            none();\n        }\n    }"),
    )

    fun `test an if let with no else becomes a match`() = apply(
        "Replace 'if let' with 'match'",
        body("    <caret>if let Some(x) = find(n) {\n        take(x);\n    }"),
        body("    match find(n) {\n        Some(x) => {\n            take(x);\n        }\n        _ => {}\n    }"),
    )

    fun `test an if let with an else if becomes a match`() = apply(
        "Replace 'if let' with 'match'",
        body("    <caret>if let Some(x) = a { x } else if b { 1 } else { 2 };"),
        body("    match a {\n        Some(x) => { x }\n        _ => if b { 1 } else { 2 }\n    };"),
    )

    fun `test an if let as a value becomes a match`() = apply(
        "Replace 'if let' with 'match'",
        body("    let n = <caret>if let Ok(x) = a { x } else { 0 };"),
        body("    let n = match a {\n        Ok(x) => { x }\n        _ => { 0 }\n    };"),
    )

    fun `test no match from a plain if`() = none("Replace 'if let'", body("    <caret>if a { 1 } else { 2 };"))

    fun `test no match from an if let with more conditions`() = none("Replace 'if let'", body("    <caret>if let Some(x) = a && x > 2 { 1 } else { 2 };"))

    fun `test no match from an else if let`() = none("Replace 'if let'", body("    if a { 1 } else <caret>if let Some(x) = b { 2 } else { 3 };"))

    fun `test a match becomes an if let`() = apply(
        "Replace 'match' with 'if let'",
        body("    <caret>match find(n) {\n        Some(x) => {\n            take(x);\n        }\n        _ => {\n            none();\n        }\n    }"),
        body("    if let Some(x) = find(n) {\n        take(x);\n    } else {\n        none();\n    }"),
    )

    fun `test a match of expressions becomes an if let`() = apply(
        "Replace 'match' with 'if let'",
        body("    let n = <caret>match a {\n        Ok(x) => x,\n        _ => 0,\n    };"),
        body("    let n = if let Ok(x) = a {\n        x\n    } else {\n        0\n    };"),
    )

    fun `test a match with an empty rest becomes an if let with no else`() = apply(
        "Replace 'match' with 'if let'",
        body("    <caret>match a {\n        Some(x) => take(x),\n        _ => {}\n    }"),
        body("    if let Some(x) = a {\n        take(x)\n    }"),
    )

    fun `test a match with a unit rest becomes an if let with no else`() = apply(
        "Replace 'match' with 'if let'",
        body("    <caret>match a {\n        Some(x) => take(x),\n        _ => (),\n    }"),
        body("    if let Some(x) = a {\n        take(x)\n    }"),
    )

    fun `test no if let from three arms`() = none("Replace 'match'", body("    <caret>match a {\n        1 => x,\n        2 => y,\n        _ => 0,\n    };"))

    fun `test no if let without a rest`() = none("Replace 'match'", body("    <caret>match a {\n        Some(x) => x,\n        None => 0,\n    };"))

    fun `test no if let from a guarded arm`() = none("Replace 'match'", body("    <caret>match a {\n        Some(x) if x > 1 => x,\n        _ => 0,\n    };"))

    fun `test no if let from a match with a comment`() = none("Replace 'match'", body("    <caret>match a {\n        // the usual\n        Some(x) => x,\n        _ => 0,\n    };"))

    // Remaining arms

    private val shape = "enum Shape { Dot, Circle(u8), Rect { w: u8, h: u8 } }\n"

    fun `test the remaining arms of an enum`() = apply(
        "Add remaining arms",
        shape + "fn f(s: Shape) -> u8 {\n    <caret>match s {\n        Shape::Dot => 0,\n    }\n}\n",
        shape + "fn f(s: Shape) -> u8 {\n    match s {\n        Shape::Dot => 0,\n        Shape::Circle(..) => todo!(),\n        Shape::Rect { .. } => todo!(),\n    }\n}\n",
    )

    fun `test all arms of an empty match`() = apply(
        "Add remaining arms",
        shape + "fn f(s: Shape) -> u8 {\n    <caret>match s {\n    }\n}\n",
        shape + "fn f(s: Shape) -> u8 {\n    match s {\n        Shape::Dot => todo!(),\n        Shape::Circle(..) => todo!(),\n        Shape::Rect { .. } => todo!(),\n    }\n}\n",
    )

    fun `test all arms of a match with nothing between its braces`() = apply(
        "Add remaining arms",
        shape + "fn f(s: Shape) -> u8 {\n    <caret>match s {}\n}\n",
        shape + "fn f(s: Shape) -> u8 {\n    match s {\n        Shape::Dot => todo!(),\n        Shape::Circle(..) => todo!(),\n        Shape::Rect { .. } => todo!(),\n    }\n}\n",
    )

    fun `test the remaining arms after one with no comma`() = apply(
        "Add remaining arms",
        shape + "fn f(s: Shape) -> u8 {\n    <caret>match s {\n        Shape::Dot | Shape::Circle(_) => 0\n    }\n}\n",
        shape + "fn f(s: Shape) -> u8 {\n    match s {\n        Shape::Dot | Shape::Circle(_) => 0,\n        Shape::Rect { .. } => todo!(),\n    }\n}\n",
    )

    fun `test the remaining arms after a block`() = apply(
        "Add remaining arms",
        shape + "fn f(s: Shape) -> u8 {\n    <caret>match s {\n        Shape::Rect { w, h } => { w + h }\n        Shape::Dot => 0,\n    }\n}\n",
        shape + "fn f(s: Shape) -> u8 {\n    match s {\n        Shape::Rect { w, h } => { w + h }\n        Shape::Dot => 0,\n        Shape::Circle(..) => todo!(),\n    }\n}\n",
    )

    fun `test the remaining arms as the arms name the enum`() = apply(
        "Add remaining arms",
        shape + "use Shape::*;\nfn f(s: Shape) -> u8 {\n    <caret>match s {\n        Dot => 0,\n    }\n}\n",
        shape + "use Shape::*;\nfn f(s: Shape) -> u8 {\n    match s {\n        Dot => 0,\n        Circle(..) => todo!(),\n        Rect { .. } => todo!(),\n    }\n}\n",
    )

    fun `test the remaining arms of an enum that only the arms name`() = apply(
        "Add remaining arms",
        shape + "fn f() -> u8 {\n    <caret>match make().pick() {\n        Shape::Circle(r) => r,\n    }\n}\n",
        shape + "fn f() -> u8 {\n    match make().pick() {\n        Shape::Circle(r) => r,\n        Shape::Dot => todo!(),\n        Shape::Rect { .. } => todo!(),\n    }\n}\n",
    )

    fun `test a guarded arm does not cover its variant`() = apply(
        "Add remaining arms",
        shape + "fn f(s: Shape) -> u8 {\n    <caret>match s {\n        Shape::Circle(r) if r > 2 => r,\n        Shape::Dot => 0,\n        Shape::Rect { .. } => 1,\n    }\n}\n",
        shape + "fn f(s: Shape) -> u8 {\n    match s {\n        Shape::Circle(r) if r > 2 => r,\n        Shape::Dot => 0,\n        Shape::Rect { .. } => 1,\n        Shape::Circle(..) => todo!(),\n    }\n}\n",
    )

    fun `test no arms to add to a full match`() =
        none("Add remaining", shape + "fn f(s: Shape) -> u8 {\n    <caret>match s {\n        Shape::Dot => 0,\n        Shape::Circle(_) | Shape::Rect { .. } => 1,\n    }\n}\n")

    fun `test no arms to add after a rest`() =
        none("Add remaining", shape + "fn f(s: Shape) -> u8 {\n    <caret>match s {\n        Shape::Dot => 0,\n        _ => 1,\n    }\n}\n")

    fun `test no arms to add after a variable`() =
        none("Add remaining", shape + "fn f(s: Shape) -> u8 {\n    <caret>match s {\n        Shape::Dot => 0,\n        other => 1,\n    }\n}\n")

    fun `test no arms to add for a number`() = none("Add remaining", "fn f(n: u8) -> u8 {\n    <caret>match n {\n        0 => 0,\n    }\n}\n")

    // pub

    fun `test make a function public`() = apply("Make public", "fn si<caret>ze() -> u8 { 4 }\n", "pub fn size() -> u8 { 4 }\n")

    fun `test make a function public from its keyword`() = apply("Make public", "<caret>fn size() -> u8 { 4 }\n", "pub fn size() -> u8 { 4 }\n")

    fun `test make a struct public below its attributes`() = apply(
        "Make public",
        "/// A pause.\n#[derive(Drop)]\nstruct Pau<caret>se;\n",
        "/// A pause.\n#[derive(Drop)]\npub struct Pause;\n",
    )

    fun `test make a field public`() = apply("Make public", "struct Pause {\n    is_<caret>over: bool,\n}\n", "struct Pause {\n    pub is_over: bool,\n}\n")

    fun `test make a const fn public`() = apply("Make public", "const fn si<caret>ze() -> u8 { 4 }\n", "pub const fn size() -> u8 { 4 }\n")

    fun `test make a method public`() =
        apply("Make public", "impl Pause {\n    fn en<caret>d(&self) {}\n}\n", "impl Pause {\n    pub fn end(&self) {}\n}\n")

    fun `test make a module public`() = apply("Make public", "mod <caret>deep;\n", "pub mod deep;\n")

    fun `test make a crate's item public`() = apply("Make public", "pub(crate) fn si<caret>ze() {}\n", "pub fn size() {}\n")

    fun `test make a function private`() = apply("Make private", "pub fn si<caret>ze() -> u8 { 4 }\n", "fn size() -> u8 { 4 }\n")

    fun `test make a crate's item private`() = apply("Make private", "pub(crate) struct Pau<caret>se;\n", "struct Pause;\n")

    fun `test make a field private`() = apply("Make private", "struct Pause {\n    pub is_<caret>over: bool,\n}\n", "struct Pause {\n    is_over: bool,\n}\n")

    fun `test make private from the pub`() = apply("Make private", "p<caret>ub fn size() {}\n", "fn size() {}\n")

    fun `test make public from a narrower pub`() = apply("Make public", "<caret>pub(crate) fn size() {}\n", "pub fn size() {}\n")

    fun `test nothing public is made public`() = none("Make public", "pub fn si<caret>ze() {}\n")

    fun `test nothing private is made private`() = none("Make private", "fn si<caret>ze() {}\n")

    fun `test no pub in a trait`() = none("Make public", "trait Sized {\n    fn si<caret>ze(&self) -> u8;\n}\n")

    fun `test no pub in a trait's impl`() = none("Make public", "impl Sized for Pause {\n    fn si<caret>ze(&self) -> u8 { 1 }\n}\n")

    fun `test no pub in a body`() = none("Make public", "fn f() {\n    fn in<caret>ner() {}\n}\n")

    fun `test no pub for a variant's field`() = none("Make public", "enum Shape {\n    Rect { <caret>w: u8 },\n}\n")

    fun `test no pub from a parameter`() = none("Make public", "fn size(n<caret>: u8) {}\n")

    // Lists

    fun `test arguments go on separate lines`() = apply(
        "Put elements on separate lines",
        body("    send(fir<caret>st, second + 1);"),
        body("    send(\n        first,\n        second + 1,\n    );"),
    )

    fun `test parameters go on separate lines`() = apply(
        "Put elements on separate lines",
        "impl Pause {\n    fn send(&self, <caret>first: u8, second: Vec<(u8, u8)>) {}\n}\n",
        "impl Pause {\n    fn send(\n        &self,\n        first: u8,\n        second: Vec<(u8, u8)>,\n    ) {}\n}\n",
    )

    fun `test the fields of a literal go on separate lines`() = apply(
        "Put elements on separate lines",
        body("    let r = Rect { w: 1<caret>, h: 2, ..base };"),
        body("    let r = Rect {\n        w: 1,\n        h: 2,\n        ..base\n    };"),
    )

    fun `test the names of a use go on separate lines`() = apply(
        "Put elements on separate lines",
        "use core::mem::{sw<caret>ap, take};\n",
        "use core::mem::{\n    swap,\n    take,\n};\n",
    )

    fun `test an array goes on separate lines`() = apply(
        "Put elements on separate lines",
        body("    let a = [1<caret>, 2];"),
        body("    let a = [\n        1,\n        2,\n    ];"),
    )

    fun `test the inner list is the one that is taken`() = apply(
        "Put elements on separate lines",
        body("    send(first, pair(a<caret>, b));"),
        body("    send(first, pair(\n        a,\n        b,\n    ));"),
    )

    fun `test a trailing comma is not doubled`() = apply(
        "Put elements on separate lines",
        body("    send(fir<caret>st, second,);"),
        body("    send(\n        first,\n        second,\n    );"),
    )

    fun `test no chopping one argument`() = none("Put elements", body("    send(fir<caret>st);"))

    fun `test no chopping a repeated array`() = none("Put elements", body("    let a = [0<caret>; 4];"))

    fun `test no chopping a macro's arguments`() = none("Put elements", body("    println!(\"{}\", fir<caret>st);"))

    fun `test no chopping what is chopped`() = none("Put elements on separate", body("    send(\n        fir<caret>st,\n        second,\n    );"))

    fun `test arguments go on one line`() = apply(
        "Put elements on one line",
        body("    send(\n        fir<caret>st,\n        second + 1,\n    );"),
        body("    send(first, second + 1);"),
    )

    fun `test the fields of a literal go on one line`() = apply(
        "Put elements on one line",
        body("    let r = Rect {\n        w: 1<caret>,\n        h: 2,\n        ..base\n    };"),
        body("    let r = Rect { w: 1, h: 2, ..base };"),
    )

    fun `test the names of a use go on one line`() = apply(
        "Put elements on one line",
        "use core::mem::{\n    sw<caret>ap,\n    take,\n};\n",
        "use core::mem::{swap, take};\n",
    )

    fun `test no joining what is on one line`() = none("Put elements on one", body("    send(fir<caret>st, second);"))

    fun `test no joining a list with a comment`() = none("Put elements", body("    send(\n        fir<caret>st, // the first\n        second,\n    );"))

    fun `test no joining an argument of several lines`() = none("Put elements on one", body("    send(\n        fir<caret>st,\n        |x| {\n            x\n        },\n    );"))

    // Clauses

    fun `test add an ensures`() = apply(
        "Add 'ensures'",
        "pub fn ha<caret>lf(n: u8) -> u8 {\n    n / 2\n}\n",
        "pub fn half(n: u8) -> u8\n    ensures { <caret> }\n{\n    n / 2\n}\n",
    )

    fun `test add a requires`() = apply(
        "Add 'requires'",
        "pub <caret>fn half(n: u8) -> u8 {\n    n / 2\n}\n",
        "pub fn half(n: u8) -> u8\n    requires { <caret> }\n{\n    n / 2\n}\n",
    )

    fun `test add an ensures after the others`() = apply(
        "Add 'ensures'",
        "pub fn ha<caret>lf(n: u8) -> u8\n    requires { n > 0 }\n    ensures { result < n }\n{\n    n / 2\n}\n",
        "pub fn half(n: u8) -> u8\n    requires { n > 0 }\n    ensures { result < n }\n    ensures { <caret> }\n{\n    n / 2\n}\n",
    )

    fun `test add a requires after the other requires`() = apply(
        "Add 'requires'",
        "pub fn ha<caret>lf(n: u8) -> u8\n    requires { n > 0 }\n    ensures { result < n }\n{\n    n / 2\n}\n",
        "pub fn half(n: u8) -> u8\n    requires { n > 0 }\n    requires { <caret> }\n    ensures { result < n }\n{\n    n / 2\n}\n",
    )

    fun `test add a requires before an ensures`() = apply(
        "Add 'requires'",
        "pub fn ha<caret>lf(n: u8) -> u8\n    ensures { result < n }\n{\n    n / 2\n}\n",
        "pub fn half(n: u8) -> u8\n    requires { <caret> }\n    ensures { result < n }\n{\n    n / 2\n}\n",
    )

    fun `test add a clause after a where`() = apply(
        "Add 'ensures'",
        "fn ta<caret>ke<T>(it: T) -> T\nwhere\n    T: Drop,\n{\n    it\n}\n",
        "fn take<T>(it: T) -> T\nwhere\n    T: Drop,\n    ensures { <caret> }\n{\n    it\n}\n",
    )

    fun `test add a clause to a method`() = apply(
        "Add 'ensures'",
        "impl Pause {\n    #[total]\n    pub fn en<caret>d(&self) -> bool {\n        self.is_over\n    }\n}\n",
        "impl Pause {\n    #[total]\n    pub fn end(&self) -> bool\n        ensures { <caret> }\n    {\n        self.is_over\n    }\n}\n",
    )

    fun `test add a clause to a function with no body`() = apply(
        "Add 'ensures'",
        "trait Sized {\n    fn si<caret>ze(&self) -> u8;\n}\n",
        "trait Sized {\n    fn size(&self) -> u8\n        ensures { <caret> };\n}\n",
    )

    fun `test no clause to add in a trait's impl`() = none("Add 'ensures'", "impl Sized for Pause {\n    fn si<caret>ze(&self) -> u8 { 1 }\n}\n")

    fun `test no clause to add from a parameter`() = none("Add 'requires'", "fn size(n<caret>: u8) {}\n")

    fun `test name a clause`() {
        apply(
            "Name the clause",
            "pub fn half(n: u8) -> u8\n    ens<caret>ures { result < n }\n{\n    n / 2\n}\n",
            "pub fn half(n: u8) -> u8\n    ensures <selection>name</selection> { result < n }\n{\n    n / 2\n}\n",
        )
        myFixture.type("smaller")
        myFixture.checkResult("pub fn half(n: u8) -> u8\n    ensures smaller { result < n }\n{\n    n / 2\n}\n")
    }

    fun `test name a requires`() = apply(
        "Name the clause",
        "pub fn half(n: u8) -> u8\n    <caret>requires { n > 0 }\n{\n    n / 2\n}\n",
        "pub fn half(n: u8) -> u8\n    requires <selection>name</selection> { n > 0 }\n{\n    n / 2\n}\n",
    )

    fun `test no name for a clause that has one`() = none("Name the clause", "fn half(n: u8) -> u8\n    ens<caret>ures small { result < n }\n{\n    n / 2\n}\n")

    fun `test no name for a clause of raw memory`() = none("Name the clause", "fn half(n: u8)\n    req<caret>uires* { specs.bytes_at n 1 }\n{}\n")

    fun `test no name for a total_if`() = none("Name the clause", "fn half(n: u8)\n    total<caret>_if { n > 0 }\n{}\n")

    // derive(Drop)

    fun `test add derive Drop`() = apply(
        "Add '#[derive(Drop)]'",
        "struct Pau<caret>se {\n    is_over: bool,\n}\n",
        "#[derive(Drop)]\nstruct Pause {\n    is_over: bool,\n}\n",
    )

    fun `test add derive Drop below a comment and before pub`() = apply(
        "Add '#[derive(Drop)]'",
        "/// A pause.\npub <caret>struct Pause;\n",
        "/// A pause.\n#[derive(Drop)]\npub struct Pause;\n",
    )

    fun `test add Drop to the derives`() = apply(
        "Add '#[derive(Drop)]'",
        "#[derive(Clone, Debug)]\nenum Sha<caret>pe { Dot }\n",
        "#[derive(Clone, Debug, Drop)]\nenum Shape { Dot }\n",
    )

    fun `test add Drop to derives that end in a comma`() = apply(
        "Add '#[derive(Drop)]'",
        "#[derive(Clone,)]\nenum Sha<caret>pe { Dot }\n",
        "#[derive(Clone, Drop)]\nenum Shape { Dot }\n",
    )

    fun `test add derive Drop in a module`() = apply(
        "Add '#[derive(Drop)]'",
        "mod deep {\n    #[repr(C)]\n    struct Pau<caret>se;\n}\n",
        "mod deep {\n    #[repr(C)]\n    #[derive(Drop)]\n    struct Pause;\n}\n",
    )

    fun `test no derive Drop twice`() = none("Add '#[derive", "#[derive(Clone, Drop)]\nstruct Pau<caret>se;\n")

    fun `test no derive Drop for a Copy type`() = none("Add '#[derive", "#[derive(Clone, Copy)]\nstruct Pau<caret>se;\n")

    fun `test no derive Drop beside derive_where`() = none("Add '#[derive", "#[derive_where(Drop)]\nstruct Pau<caret>se<T>(T);\n")

    fun `test no derive Drop for a type with a destructor`() =
        none("Add '#[derive", "struct Pau<caret>se;\nimpl Drop for Pause {\n    fn drop(&mut self) {}\n}\n")

    fun `test no derive Drop for a function`() = none("Add '#[derive", "fn pau<caret>se() {}\n")

    // Elsewhere

    fun `test nothing in an AnTT file`() {
        myFixture.configureByText("Lib.antt", "pub si<caret>ze : ℕ\n")
        assertEmpty(myFixture.availableIntentions.filter { it.familyName == "Make public" })
    }

    // The examples of the settings

    fun `test each description's example is what the intention does`() {
        val folders = File("backend/src/main/resources/intentionDescriptions").listFiles { it -> it.isDirectory }!!.sortedBy { it.name }
        assertEquals(22, folders.size)
        for (folder in folders) {
            assertTrue(folder.name, folder.resolve("description.html").readText().contains("<body>"))
            // Those that write into another file have no example of one file.
            if (!folder.resolve("before.rt.template").exists()) continue
            // An import's example needs the module that the name comes from.
            if (folder.name == "ImportIntention") continue
            val before = folder.resolve("before.rt.template").readText()
            val after = folder.resolve("after.rt.template").readText()
            val at = before.indexOf("<spot>")
            assertTrue(folder.name, at >= 0 && "<spot>" in after)
            val plain = before.replace("<spot>", "").replace("</spot>", "")
            myFixture.configureByText("lib.rt", plain.substring(0, at) + "<caret>" + plain.substring(at))
            val action = myFixture.availableIntentions.firstOrNull { it.javaClass.simpleName == folder.name || unwrapped(it) == folder.name }
                ?: error("${folder.name} is not there for its own example")
            myFixture.launchAction(action)
            val expected = after.replace("<spot>", "").replace("</spot>", "")
            assertEquals(folder.name, expected.replace("{  }", "{ }"), myFixture.editor.document.text.replace("{  }", "{ }"))
        }
    }

    private fun unwrapped(action: com.intellij.codeInsight.intention.IntentionAction): String =
        com.intellij.codeInsight.intention.IntentionActionDelegate.unwrap(action).javaClass.simpleName
}
