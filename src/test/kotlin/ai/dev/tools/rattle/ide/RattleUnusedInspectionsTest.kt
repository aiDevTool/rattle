package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.inspections.RattleNamingInspection
import ai.dev.tools.rattle.ide.inspections.RattleUnusedImportInspection
import ai.dev.tools.rattle.ide.inspections.RattleUnusedVariableInspection
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RattleUnusedInspectionsTest : BasePlatformTestCase() {
    private fun check(text: String, vararg others: Pair<String, String>) {
        myFixture.enableInspections(RattleUnusedVariableInspection(), RattleUnusedImportInspection(), RattleNamingInspection())
        for ((path, content) in others) myFixture.addFileToProject(path, content)
        val file = myFixture.addFileToProject("sift/src/lib.rt", text)
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.checkHighlighting(true, false, true)
    }

    private fun fix(name: String, before: String, after: String, vararg others: Pair<String, String>) {
        myFixture.enableInspections(RattleUnusedVariableInspection(), RattleUnusedImportInspection(), RattleNamingInspection())
        for ((path, content) in others) myFixture.addFileToProject(path, content)
        val file = myFixture.addFileToProject("sift/src/lib.rt", before)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.launchAction(myFixture.getAllQuickFixes().single { it.text == name })
        myFixture.checkResult(after)
    }

    private fun unusedVariable(name: String) = "<warning descr=\"Variable '$name' is never used\">$name</warning>"

    private fun unusedParameter(name: String) = "<warning descr=\"Parameter '$name' is never used\">$name</warning>"

    private fun unusedImport(name: String) = "<warning descr=\"Unused import '$name'\">$name</warning>"

    // Variables

    fun `test a variable that nothing reads`() = check("fn f() -> u8 {\n    let ${unusedVariable("n")} = 4;\n    let m = 5;\n    m\n}\n")

    fun `test a variable with an underscore is meant so`() = check("fn f() {\n    let _n = make();\n    let _ = make();\n}\n")

    fun `test a variable that a macro reads`() = check("fn f() {\n    let n = 4;\n    println!(\"{}\", n);\n}\n")

    fun `test a variable that a text names`() = check("fn f() {\n    let n = 4;\n    println!(\"{n} and {n:?}\");\n}\n")

    fun `test a variable that a clause reads`() = check("fn f(n: u8) -> u8\n    ensures { result ≤ n }\n{\n    4\n}\n")

    fun `test a variable that a prove reads`() = check("fn f() {\n    let left = 4;\n    prove! { left < 256 };\n}\n")

    fun `test a variable that a closure reads`() = check("fn f() -> u8 {\n    let n = 4;\n    let add = |m: u8| m + n;\n    add(1)\n}\n")

    fun `test a parameter that nothing reads`() = check("fn f(${unusedParameter("n")}: u8, m: u8) -> u8 {\n    m\n}\n")

    fun `test a closure's parameter that nothing reads`() = check("fn f() -> u8 {\n    let one = |${unusedVariable("m")}: u8| 1;\n    one(2)\n}\n")

    fun `test the parameters of a trait and of its impl are the trait's`() = check(
        "trait Sized {\n    fn size(&self, scale: u8) -> u8;\n    fn twice(&self, scale: u8) -> u8 { 2 }\n}\n" +
            "struct Pause;\nimpl Sized for Pause {\n    fn size(&self, scale: u8) -> u8 { 1 }\n}\n",
    )

    fun `test the parameters of a function with no body`() = check("extern \"C\" {\n    fn write(fd: i32, count: usize) -> isize;\n}\n")

    fun `test the parameters of a function with an attribute`() = check("#[test_case]\nfn f(n: u8) {}\n")

    fun `test a method's parameter that nothing reads`() =
        check("struct Pause;\nimpl Pause {\n    fn size(&self, ${unusedParameter("scale")}: u8) -> u8 { 1 }\n}\n")

    fun `test a variable of a pattern`() =
        check("fn f(pair: (u8, u8)) -> u8 {\n    let (a, ${unusedVariable("b")}) = pair;\n    a\n}\n")

    fun `test a variable of an arm`() = check(
        "fn f(n: Option<u8>) -> u8 {\n    match n {\n        Some(${unusedVariable("x")}) => 1,\n        None => 0,\n    }\n}\n",
    )

    fun `test a variant in a pattern is no variable`() = check(
        "enum Shape { Dot, Line }\nuse Shape::*;\nfn f(s: Shape) -> u8 {\n    match s {\n        Dot => 1,\n        Line => 0,\n    }\n}\n",
    )

    fun `test a loop's variable`() = check("fn f(list: &[u8]) {\n    for ${unusedVariable("x")} in list {}\n}\n")

    fun `test a variable that is only written`() = check("fn f() {\n    let mut n = 4;\n    n = 5;\n}\n")

    fun `test a variable of a macro's rules is no code`() = check("macro_rules! twice {\n    (\$x:expr) => {{ let y = \$x; 2 }};\n}\n")

    fun `test rename an unused variable`() = fix(
        "Rename to '_n'",
        "fn f() {\n    let <caret>n = 4;\n}\n",
        "fn f() {\n    let _n = 4;\n}\n",
    )

    fun `test rename an unused field's variable`() = fix(
        "Rename to '_w'",
        "struct Rect { w: u8, h: u8 }\nfn f(r: Rect) -> u8 {\n    let Rect { <caret>w, h } = r;\n    h\n}\n",
        "struct Rect { w: u8, h: u8 }\nfn f(r: Rect) -> u8 {\n    let Rect { w: _w, h } = r;\n    h\n}\n",
    )

    // Imports

    private val deep = "sift/src/deep.rt" to "pub struct Pause;\npub struct Rest;\npub fn make() -> Pause { Pause }\npub trait Sized { fn size(&self) -> u8; }\npub const LIMIT: u8 = 4;\n"

    fun `test an import that nothing writes`() {
        // The file has a `mod` line, so a file of its own is checked.
        myFixture.addFileToProject("sift/src/lib.rt", "mod deep;\nmod user;\n")
        myFixture.addFileToProject(deep.first, deep.second)
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        val file = myFixture.addFileToProject(
            "sift/src/user.rt",
            "use crate::deep::${unusedImport("Pause")};\nuse crate::deep::{${unusedImport("Rest")}, make, ${unusedImport("LIMIT")}};\nuse crate::deep::Sized;\n" +
                "use crate::deep::Rest as ${unusedImport("Other")};\nuse crate::nowhere::Lost;\nuse crate::deep::*;\npub use crate::deep::Pause as Shown;\n" +
                "#[cfg(test)]\nuse crate::deep::LIMIT as Top;\nfn f() {\n    make();\n}\n",
        )
        myFixture.enableInspections(RattleUnusedImportInspection())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.checkHighlighting(true, false, true)
    }

    private fun user(text: String) {
        myFixture.addFileToProject("sift/src/lib.rt", "mod deep;\nmod user;\n")
        myFixture.addFileToProject(deep.first, deep.second)
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        val file = myFixture.addFileToProject("sift/src/user.rt", text)
        myFixture.enableInspections(RattleUnusedImportInspection())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
    }

    fun `test an import that a type writes`() {
        user("use crate::deep::Pause;\nfn f(p: Pause) {}\n")
        myFixture.checkHighlighting(true, false, true)
    }

    fun `test an import that a macro writes`() {
        user("use crate::deep::LIMIT;\nfn f() {\n    println!(\"{}\", LIMIT);\n}\n")
        myFixture.checkHighlighting(true, false, true)
    }

    fun `test an import that a derive writes`() {
        user("use crate::deep::Rest;\n#[derive(Rest)]\nstruct S;\n")
        myFixture.checkHighlighting(true, false, true)
    }

    fun `test an import that an inner module reaches`() {
        user("use crate::deep::Pause;\nmod inner {\n    fn f(p: super::Pause) {}\n}\n")
        myFixture.checkHighlighting(true, false, true)
    }

    fun `test nothing is said in a file with mod lines`() {
        myFixture.addFileToProject("sift/src/user/child.rt", "")
        user("mod child;\nuse crate::deep::Pause;\n")
        myFixture.checkHighlighting(true, false, true)
    }

    fun `test remove an import`() {
        user("use crate::deep::make;\nuse crate::deep::Pau<caret>se;\n\nfn f() {\n    make();\n}\n")
        myFixture.launchAction(myFixture.getAllQuickFixes().single { it.text == "Remove the unused import" })
        myFixture.checkResult("use crate::deep::make;\n\nfn f() {\n    make();\n}\n")
    }

    fun `test remove an import of a group`() {
        user("use crate::deep::{Re<caret>st, make};\nfn f() {\n    make();\n}\n")
        myFixture.launchAction(myFixture.getAllQuickFixes().single { it.text == "Remove the unused import" })
        myFixture.checkResult("use crate::deep::{make};\nfn f() {\n    make();\n}\n")
    }

    fun `test remove the last import of a group`() {
        user("use crate::deep::{make, Re<caret>st};\nfn f() {\n    make();\n}\n")
        myFixture.launchAction(myFixture.getAllQuickFixes().single { it.text == "Remove the unused import" })
        myFixture.checkResult("use crate::deep::{make};\nfn f() {\n    make();\n}\n")
    }

    fun `test remove an import of a group of several lines`() {
        user("use crate::deep::{\n    make,\n    Re<caret>st,\n    Pause,\n};\nfn f(p: Pause) {\n    make();\n}\n")
        myFixture.launchAction(myFixture.getAllQuickFixes().single { it.text == "Remove the unused import" })
        myFixture.checkResult("use crate::deep::{\n    make,\n    Pause,\n};\nfn f(p: Pause) {\n    make();\n}\n")
    }

    // Names

    private fun odd(kind: String, name: String, shape: String) = "<weak_warning descr=\"$kind '$name' should be written in $shape\">$name</weak_warning>"

    fun `test the shapes of names`() = check(
        "struct ${odd("Struct", "pause_one", "CamelCase")};\nstruct Utf8;\nstruct X86_64;\nstruct ${odd("Struct", "Utf8_Reader", "CamelCase")};\n" +
            "enum Shape { Dot, ${odd("Variant", "small_dot", "CamelCase")} }\n" +
            "trait ${odd("Trait", "sized", "CamelCase")} {}\ntype ${odd("Type", "small", "CamelCase")} = u8;\ntype c_int = i32;\n" +
            "pub fn ${odd("Function", "makeIt", "snake_case")}<${odd("Type parameter", "t", "CamelCase")}, const N: usize, const ${odd("Constant", "m", "UPPER_CASE")}: usize>() {}\n" +
            "pub fn make_it_2() {}\npub fn _hidden() {}\n" +
            "mod ${odd("Module", "Deep", "snake_case")} {}\n" +
            "struct Rect { w: u8, ${odd("Field", "sideH", "snake_case")}: u8 }\n" +
            "const LIMIT_2: u8 = 4;\nconst ${odd("Constant", "limit", "UPPER_CASE")}: u8 = 4;\nstatic ${odd("Static", "Top", "UPPER_CASE")}: u8 = 4;\n" +
            "pub fn g(${odd("Variable", "Count", "snake_case")}: u8) -> u8 {\n    let ${odd("Variable", "leftSide", "snake_case")} = Count;\n    leftSide\n}\n",
    )

    fun `test names under an allowance`() = check(
        "#[allow(non_camel_case_types)]\nstruct pause_one;\n#[allow(non_snake_case)]\npub fn makeIt() {}\n" +
            "#[allow(non_upper_case_globals)]\nconst limit: u8 = 4;\n" +
            "#[allow(nonstandard_style)]\nmod Deep {\n    pub fn makeIt() {}\n}\n" +
            "extern \"C\" {\n    fn writeAll(fd: i32) -> isize;\n}\n#[no_mangle]\npub extern \"C\" fn startUp() {}\n" +
            "#[repr(C)]\nstruct timespec { tvSec: i64 }\n",
    )

    fun `test a variant in a pattern is no variable's name`() = check(
        "enum Shape { Dot, Line }\nuse Shape::*;\npub fn f(s: Shape) -> u8 {\n    match s {\n        Dot => 1,\n        Line => 0,\n    }\n}\n",
    )
}
