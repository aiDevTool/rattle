package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.project.RtBuildFile
import ai.dev.tools.rattle.psi.RtFile

/** Names that mean something of another file: modules, other crates, the prelude. */
class RtCrateResolveTest : RtResolveTestBase() {
    private fun library(name: String, vararg deps: String): String =
        "rattle_library(\n    name = \"$name\",\n    deps = [${deps.joinToString(", ") { "\"$it\"" }}],\n)\n"

    // The files of modules

    fun `test a module's file`() = check(
        "src/lib.rt" to "mod shapes;\nfn f() { shapes::⟦area⟧(); }",
        "src/shapes.rt" to "pub fn ⟪area⟫() {}",
    )

    fun `test a module names its file's line`() = check(
        "src/lib.rt" to "mod ⟪shapes⟫;\nfn f() { ⟦shapes⟧::area(); }",
        "src/shapes.rt" to "pub fn area() {}",
    )

    fun `test a module's folder`() = check(
        "src/lib.rt" to "mod shapes;\nfn f() { shapes::⟦area⟧(); }",
        "src/shapes/mod.rt" to "pub fn ⟪area⟫() {}",
    )

    fun `test a module of a module`() = check(
        "src/main.rt" to "mod shapes;\nfn f() { shapes::round::⟦circle⟧(); }",
        "src/shapes.rt" to "pub mod round;",
        "src/shapes/round.rt" to "pub fn ⟪circle⟫() {}",
    )

    fun `test a module of a folder's module`() = check(
        "src/lib.rt" to "mod shapes;\nfn f() { shapes::round::⟦circle⟧(); }",
        "src/shapes/mod.rt" to "pub mod round;",
        "src/shapes/round.rt" to "pub fn ⟪circle⟫() {}",
    )

    fun `test a file of a module in braces`() = check(
        "src/lib.rt" to "mod shapes { pub mod round; }\nfn f() { shapes::round::⟦circle⟧(); }",
        "src/shapes/round.rt" to "pub fn ⟪circle⟫() {}",
    )

    fun `test a module with a path`() = check(
        "src/lib.rt" to "#[path = \"other/place.rt\"]\nmod shapes;\nfn f() { shapes::⟦area⟧(); }",
        "src/other/place.rt" to "pub fn ⟪area⟫() {}",
    )

    fun `test a module with no file`() = check(
        "src/lib.rt" to "mod shapes;\nfn f() { shapes::⟦area⟧(); }",
    )

    fun `test crate from a module's file`() = check(
        "src/lib.rt" to "mod shapes;\npub fn ⟪helper⟫() {}",
        "src/shapes.rt" to "fn f() { crate::⟦helper⟧(); }",
    )

    fun `test crate from a deep file`() = check(
        "src/lib.rt" to "mod a;\npub fn ⟪helper⟫() {}",
        "src/a.rt" to "mod b;",
        "src/a/b.rt" to "use crate::⟦helper⟧;",
    )

    fun `test super from a module's file`() = check(
        "src/lib.rt" to "mod shapes;\npub fn ⟪helper⟫() {}",
        "src/shapes.rt" to "fn f() { super::⟦helper⟧(); }",
    )

    fun `test super from a deep file`() = check(
        "src/lib.rt" to "mod a;",
        "src/a.rt" to "mod b;\npub fn ⟪helper⟫() {}",
        "src/a/b.rt" to "fn f() { super::⟦helper⟧(); }",
    )

    fun `test super from a file of a module in braces`() = check(
        "src/lib.rt" to "mod a { pub fn ⟪helper⟫() {} mod b; }",
        "src/a/b.rt" to "fn f() { super::⟦helper⟧(); }",
    )

    fun `test super from a folder's module`() = check(
        "src/lib.rt" to "mod a;\npub fn ⟪helper⟫() {}",
        "src/a/mod.rt" to "fn f() { super::⟦helper⟧(); }",
    )

    fun `test a sibling file`() = check(
        "src/lib.rt" to "mod a;\nmod b;",
        "src/a.rt" to "pub struct ⟪Thing⟫;",
        "src/b.rt" to "use super::a::Thing;\nfn f(t: ⟦Thing⟧) {}",
    )

    fun `test an import of a module's file`() = check(
        "src/lib.rt" to "mod shapes;\nuse shapes::Circle;\nfn f(c: ⟦Circle⟧) {}",
        "src/shapes.rt" to "pub struct ⟪Circle⟫;",
    )

    fun `test a glob of a module's file`() = check(
        "src/lib.rt" to "mod shapes;\nuse shapes::*;\nfn f(c: ⟦Circle⟧) {}",
        "src/shapes.rt" to "pub struct ⟪Circle⟫;",
    )

    fun `test an impl in another file`() = check(
        "src/lib.rt" to "mod more;\npub struct Card;\nfn f() { Card::⟦extra⟧(); }",
        "src/more.rt" to "use crate::Card;\nimpl Card { pub fn ⟪extra⟫() {} }",
    )

    fun `test a method of an impl in another file`() = check(
        "src/lib.rt" to "mod more;\npub struct Card;\nfn f(c: Card) { c.⟦extra⟧(); }",
        "src/more.rt" to "impl super::Card { pub fn ⟪extra⟫(&self) {} }",
    )

    fun `test an impl of another type of that name in another file`() = check(
        "src/lib.rt" to "mod more;\npub struct Card;\nfn f() { Card::⟦extra⟧(); }",
        "src/more.rt" to "struct Card;\nimpl Card { pub fn extra() {} }",
    )

    fun `test a macro of another file`() = check(
        "src/lib.rt" to "mod macros;\nfn f() { ⟦make⟧!(); }",
        "src/macros.rt" to "macro_rules! ⟪make⟫ { () => {}; }",
    )

    // Crates

    fun `test another crate`() = check(
        "app/BUILD.bazel" to library("app", "//shapes"),
        "app/src/main.rt" to "fn main() { shapes::⟦area⟧(); }",
        "shapes/BUILD.bazel" to library("shapes"),
        "shapes/src/lib.rt" to "pub fn ⟪area⟫() {}",
    )

    fun `test a crate's name is its root`() = check(
        "app/BUILD.bazel" to library("app", "//shapes"),
        "app/src/main.rt" to "fn main() { ⟦shapes⟧::area(); }",
        "shapes/BUILD.bazel" to library("shapes"),
        "shapes/src/lib.rt" to "⟪⟫pub fn area() {}",
    )

    fun `test an import of another crate`() = check(
        "app/BUILD.bazel" to library("app", "//shapes"),
        "app/src/main.rt" to "use shapes::round::Circle;\nfn f(c: ⟦Circle⟧) {}",
        "shapes/BUILD.bazel" to library("shapes"),
        "shapes/src/lib.rt" to "pub mod round;",
        "shapes/src/round.rt" to "pub struct ⟪Circle⟫;",
    )

    fun `test a path that starts with two colons`() = check(
        "app/BUILD.bazel" to library("app", "//shapes"),
        "app/src/main.rt" to "mod shapes { pub fn area() {} }\nfn main() { ::shapes::⟦area⟧(); }",
        "shapes/BUILD.bazel" to library("shapes"),
        "shapes/src/lib.rt" to "pub fn ⟪area⟫() {}",
    )

    fun `test a module wins over a crate of its name`() = check(
        "app/BUILD.bazel" to library("app", "//shapes"),
        "app/src/main.rt" to "mod shapes { pub fn ⟪area⟫() {} }\nfn main() { shapes::⟦area⟧(); }",
        "shapes/BUILD.bazel" to library("shapes"),
        "shapes/src/lib.rt" to "pub fn area() {}",
    )

    fun `test the crate that the rule lists among two of a name`() = check(
        "app/BUILD.bazel" to library("app", "//second/shapes"),
        "app/src/main.rt" to "fn main() { shapes::⟦area⟧(); }",
        "first/shapes/BUILD.bazel" to library("shapes"),
        "first/shapes/src/lib.rt" to "pub fn area() {}",
        "second/shapes/BUILD.bazel" to library("shapes"),
        "second/shapes/src/lib.rt" to "pub fn ⟪area⟫() {}",
    )

    fun `test a crate of another repository`() = check(
        "app/BUILD.bazel" to library("app", "@rattle//library/shapes"),
        "app/src/main.rt" to "fn main() { shapes::⟦area⟧(); }",
        "library/shapes/BUILD.bazel" to library("shapes"),
        "library/shapes/src/lib.rt" to "pub fn ⟪area⟫() {}",
        "other/shapes/BUILD.bazel" to library("shapes"),
        "other/shapes/src/lib.rt" to "pub fn area() {}",
    )

    fun `test a crate with a target's name`() = check(
        "app/BUILD.bazel" to library("app", "//pkg:shapes"),
        "app/src/main.rt" to "fn main() { shapes::⟦area⟧(); }",
        "pkg/BUILD.bazel" to library("shapes"),
        "pkg/src/lib.rt" to "pub fn ⟪area⟫() {}",
    )

    fun `test a crate whose rule has a dot`() = check(
        "app/BUILD.bazel" to library("app", "//shapes:shapes.o3"),
        "app/src/main.rt" to "fn main() { shapes::⟦area⟧(); }",
        "shapes/BUILD.bazel" to library("shapes.o3"),
        "shapes/src/lib.rt" to "pub fn ⟪area⟫() {}",
    )

    fun `test extern crate`() = check(
        "app/BUILD.bazel" to library("app", "//shapes"),
        "app/src/main.rt" to "extern crate shapes as forms;\nfn main() { forms::⟦area⟧(); }",
        "shapes/BUILD.bazel" to library("shapes"),
        "shapes/src/lib.rt" to "pub fn ⟪area⟫() {}",
    )

    fun `test a crate that is not there`() = check(
        "app/BUILD.bazel" to library("app"),
        "app/src/main.rt" to "fn main() { shapes::⟦area⟧(); }",
    )

    fun `test an exported macro of another crate`() = check(
        "app/BUILD.bazel" to library("app", "//shapes"),
        "app/src/main.rt" to "fn main() { shapes::⟦make⟧!(); }",
        "shapes/BUILD.bazel" to library("shapes"),
        "shapes/src/lib.rt" to "mod macros;",
        "shapes/src/macros.rt" to "#[macro_export]\nmacro_rules! ⟪make⟫ { () => {}; }",
    )

    fun `test an imported macro of another crate`() = check(
        "app/BUILD.bazel" to library("app", "//shapes"),
        "app/src/main.rt" to "use shapes::make;\nfn main() { ⟦make⟧!(); }",
        "shapes/BUILD.bazel" to library("shapes"),
        "shapes/src/lib.rt" to "#[macro_export]\nmacro_rules! ⟪make⟫ { () => {}; }",
    )

    fun `test a macro that a crate keeps to itself`() = check(
        "app/BUILD.bazel" to library("app", "//shapes"),
        "app/src/main.rt" to "fn main() { ⟦make⟧!(); }",
        "shapes/BUILD.bazel" to library("shapes"),
        "shapes/src/lib.rt" to "macro_rules! make { () => {}; }",
    )

    // The prelude

    private val core = arrayOf(
        "library/core/BUILD.bazel" to library("core"),
        "library/core/src/lib.rt" to "pub mod prelude;\npub mod option;\nmod macros;",
        "library/core/src/prelude.rt" to "pub use crate::option::Option::{self, None, Some};\npub use crate::assert;",
    )

    fun `test a type of the prelude`() = check(
        *core,
        "library/core/src/option.rt" to "pub enum ⟪Option⟫<T> { None, Some(T) }",
        "library/core/src/macros.rt" to "",
        "app/src/main.rt" to "fn f(x: ⟦Option⟧<u8>) {}",
    )

    fun `test a variant of the prelude`() = check(
        *core,
        "library/core/src/option.rt" to "pub enum Option<T> { None, ⟪Some⟫(T) }",
        "library/core/src/macros.rt" to "",
        "app/src/main.rt" to "fn f() -> Option<u8> { ⟦Some⟧(1) }",
    )

    fun `test a variant of the prelude in a pattern`() = check(
        *core,
        "library/core/src/option.rt" to "pub enum Option<T> { ⟪None⟫, Some(T) }",
        "library/core/src/macros.rt" to "",
        "app/src/main.rt" to "fn f(x: Option<u8>) -> u8 { match x { ⟦None⟧ => 0, Some(n) => n } }",
    )

    fun `test a name of the prelude is no variable`() = check(
        *core,
        "library/core/src/option.rt" to "pub enum Option<T> { ⟪None⟫, Some(T) }",
        "library/core/src/macros.rt" to "",
        "app/src/main.rt" to "fn f(x: Option<u8>) -> Option<u8> { match x { None => ⟦None⟧, Some(n) => x } }",
    )

    fun `test a macro of the prelude`() = check(
        *core,
        "library/core/src/option.rt" to "pub enum Option<T> { None, Some(T) }",
        "library/core/src/macros.rt" to "#[macro_export]\nmacro_rules! ⟪assert⟫ { () => {}; }",
        "app/src/main.rt" to "fn f() { ⟦assert⟧!(true); }",
    )

    fun `test an item wins over the prelude`() = check(
        *core,
        "library/core/src/option.rt" to "pub enum Option<T> { None, Some(T) }",
        "library/core/src/macros.rt" to "",
        "app/src/main.rt" to "struct ⟪Option⟫;\nfn f(x: ⟦Option⟧) {}",
    )

    fun `test std's prelude`() = check(
        *core,
        "library/core/src/option.rt" to "pub enum Option<T> { None, Some(T) }",
        "library/core/src/macros.rt" to "",
        "library/std/BUILD.bazel" to library("std", "//library/core"),
        "library/std/src/lib.rt" to "pub mod prelude;\npub mod vec;",
        "library/std/src/prelude.rt" to "pub use crate::vec::Vec;",
        "library/std/src/vec.rt" to "pub struct ⟪Vec⟫<T> { item: T }",
        "app/src/main.rt" to "fn f(x: ⟦Vec⟧<u8>) {}",
    )

    fun `test a method of a type of the prelude`() = check(
        *core,
        "library/core/src/option.rt" to "pub enum Option<T> { None, Some(T) }\nimpl<T> Option<T> { pub fn ⟪is_some⟫(&self) -> bool { true } }",
        "library/core/src/macros.rt" to "",
        "app/src/main.rt" to "fn f(x: Option<u8>) -> bool { x.⟦is_some⟧() }",
    )

    // The model itself

    fun `test a crate's name`() {
        myFixture.addFileToProject("pkg/BUILD.bazel", library("shapes"))
        val root = myFixture.addFileToProject("pkg/src/lib.rt", "mod a;") as RtFile
        val module = myFixture.addFileToProject("pkg/src/a.rt", "") as RtFile
        assertEquals("shapes", RtCrates.crateName(root))
        assertEquals("shapes", RtCrates.crateName(module))
        assertSame(root, RtCrates.rootOf(module))
    }

    fun `test a crate with no rule has its folder's name`() {
        val root = myFixture.addFileToProject("pkg/src/lib.rt", "") as RtFile
        assertEquals("pkg", RtCrates.crateName(root))
    }

    fun `test a rule's file`() {
        val rules = RtBuildFile.parse(
            """
            # A comment with name = "no"
            load("//bazel:rules.bzl", "rattle_library", "rattle_test")

            rattle_library(
                name = "chunks",  # the crate
                const_eval = True,
                unproved = ["a-unproved"],
                deps = [
                    "//library/std",
                    ":local",
                    "@rattle//library/core",
                ] + select({"//x": ["//library/more"]}),
            )

            rattle_test(name = 'chunks.tests', test_deps = ["//tests/runner"], deps = [])
            filegroup(name = "files", srcs = glob(["**"]))
            """.trimIndent(),
        )
        assertEquals(listOf("rattle_library", "rattle_test", "filegroup"), rules.map { it.kind })
        assertEquals(listOf("chunks", "chunks.tests", "files"), rules.map { it.name })
        assertEquals(listOf("chunks", "chunks", "files"), rules.map { it.crateName })
        assertEquals(listOf("//library/std", ":local", "@rattle//library/core", "//x", "//library/more"), rules[0].deps)
        assertEquals(listOf("//tests/runner"), rules[1].testDeps)
        assertEquals(emptyList<String>(), rules[1].deps)
    }

    fun `test labels`() {
        assertEquals(RtBuildFile.Label("library/std", "std"), RtBuildFile.label("//library/std"))
        assertEquals(RtBuildFile.Label("library/std", "std"), RtBuildFile.label("@rattle//library/std"))
        assertEquals(RtBuildFile.Label("pkg", "name"), RtBuildFile.label("//pkg:name"))
        assertEquals(RtBuildFile.Label(null, "name"), RtBuildFile.label(":name"))
        assertEquals(RtBuildFile.Label("", "name"), RtBuildFile.label("//:name"))
        assertNull(RtBuildFile.label("name.txt"))
        assertNull(RtBuildFile.label("//"))
        assertEquals("shapes", RtBuildFile.label("//shapes:shapes.o3")!!.crateName)
    }

    fun `test a rule's file that is not finished`() {
        assertEquals(listOf("a"), RtBuildFile.parse("rattle_library(name = \"a\", deps = [\"//b").map { it.name })
        assertEquals(emptyList<RtBuildFile.Rule>(), RtBuildFile.parse("rattle_library(name = "))
        assertEquals(emptyList<RtBuildFile.Rule>(), RtBuildFile.parse(""))
        assertEquals(emptyList<RtBuildFile.Rule>(), RtBuildFile.parse("x = [1, 2]\nname = \"loose\"\n"))
    }
}
