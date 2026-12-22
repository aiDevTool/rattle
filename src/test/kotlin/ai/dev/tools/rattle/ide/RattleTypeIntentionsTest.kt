package ai.dev.tools.rattle.ide

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RattleTypeIntentionsTest : BasePlatformTestCase() {
    private fun apply(name: String, before: String, after: String) {
        myFixture.configureByText("lib.rt", before.trimIndent())
        val action = myFixture.availableIntentions.firstOrNull { it.text == name }
            ?: error("no '$name' among ${myFixture.availableIntentions.map { it.text }}")
        myFixture.launchAction(action)
        myFixture.checkResult(after.trimIndent())
    }

    private fun none(name: String, text: String) {
        myFixture.configureByText("lib.rt", text.trimIndent())
        assertEmpty(myFixture.availableIntentions.filter { it.text.startsWith(name) }.map { it.text })
    }

    // Types

    private val specify = "Specify the type explicitly"

    fun `test specify a call's type`() = apply(
        specify,
        "struct Point;\nfn make() -> Point { Point }\nfn f() { let <caret>p = make(); }",
        "struct Point;\nfn make() -> Point { Point }\nfn f() { let p: Point = make(); }",
    )

    fun `test specify a generic type`() = apply(
        specify,
        "enum Option<T> { None, Some(T) }\nfn f(a: &u8) { let mut o<caret> = Option::Some(a); }",
        "enum Option<T> { None, Some(T) }\nfn f(a: &u8) { let mut o: Option<&u8> = Option::Some(a); }",
    )

    fun `test no type to specify`() {
        none(specify, "fn f() { let <caret>n = 1; }")
        none(specify, "fn f() { let <caret>n = missing(); }")
        none(specify, "fn f() { let <caret>n: u8 = 1; }")
        none(specify, "fn f() { let <caret>n = |a: u8| a; }")
        none(specify, "enum Option<T> { None, Some(T) }\nfn f() { let <caret>n = Option::None; }")
        none(specify, "fn f(p: (u8, u8)) { let (<caret>a, b) = p; }")
    }

    fun `test remove a type`() = apply(
        "Remove the explicit type",
        "fn f() { let n: <caret>u8 = 1; }",
        "fn f() { let n = 1; }",
    )

    fun `test no type to remove`() {
        none("Remove the explicit type", "fn f() { let <caret>n = 1; }")
        none("Remove the explicit type", "fn f() { let <caret>n: u8; }")
        none("Remove the explicit type", "fn f() { let n: u8 = <caret>1; }")
    }

    // Imports

    private fun crates(vararg files: Pair<String, String>) {
        myFixture.addFileToProject("shapes/BUILD.bazel", "rattle_library(name = \"shapes\")")
        myFixture.addFileToProject("app/BUILD.bazel", "rattle_binary(name = \"app\", deps = [\"//shapes\"])")
        for ((path, text) in files) myFixture.addFileToProject(path, text)
    }

    private fun import(name: String, before: String, after: String) {
        val file = myFixture.addFileToProject("app/src/main.rt", before)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val action = myFixture.availableIntentions.firstOrNull { it.text == name }
            ?: error("no '$name' among ${myFixture.availableIntentions.map { it.text }}")
        myFixture.launchAction(action)
        myFixture.checkResult(after)
    }

    fun `test import from another crate`() {
        crates("shapes/src/lib.rt" to "pub mod round;\n", "shapes/src/round.rt" to "pub struct Circle;\n")
        import(
            "Import 'shapes::round::Circle'",
            "fn f(c: <caret>Circle) {}\n",
            "use shapes::round::Circle;\n\nfn f(c: Circle) {}\n",
        )
    }

    fun `test import after the other imports`() {
        crates("shapes/src/lib.rt" to "pub struct Circle;\npub struct Square;\n")
        import(
            "Import 'shapes::Circle'",
            "use shapes::Square;\n\nfn f(c: <caret>Circle, s: Square) {}\n",
            "use shapes::Square;\nuse shapes::Circle;\n\nfn f(c: Circle, s: Square) {}\n",
        )
    }

    fun `test import through the module that passes the name on`() {
        crates("shapes/src/lib.rt" to "mod round;\npub use round::Circle;\n", "shapes/src/round.rt" to "pub struct Circle;\n")
        import("Import 'shapes::Circle'", "fn f(c: <caret>Circle) {}\n", "use shapes::Circle;\n\nfn f(c: Circle) {}\n")
    }

    fun `test import from the same crate`() {
        crates("app/src/tools.rt" to "fn helper() {}\n")
        import("Import 'crate::tools::helper'", "mod tools;\n\nfn f() { <caret>helper(); }\n", "use crate::tools::helper;\n\nmod tools;\n\nfn f() { helper(); }\n")
    }

    fun `test no import of what is private, known or no item`() {
        crates("shapes/src/lib.rt" to "struct Hidden;\npub struct Circle;\nimpl Circle { pub fn area() {} }\n")
        val file = myFixture.addFileToProject(
            "app/src/main.rt",
            "use shapes::Circle;\nfn f(a: Hidden, b: Circle) { area(); }\n",
        )
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        for (word in listOf("Hidden", "Circle)", "area")) {
            myFixture.editor.caretModel.moveToOffset(file.text.indexOf(word))
            assertEmpty(word, myFixture.availableIntentions.filter { it.text.startsWith("Import") }.map { it.text })
        }
    }
}
