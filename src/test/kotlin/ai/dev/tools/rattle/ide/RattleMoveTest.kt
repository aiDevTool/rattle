package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.refactoring.RattleItemMover
import ai.dev.tools.rattle.ide.refactoring.RattleMoveItemsHandler
import ai.dev.tools.rattle.ide.refactoring.RattleMoveRefusal
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtNamedElement
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Move: items of a file's top go to another file of the crate, and every name goes on meaning what it meant. */
class RattleMoveTest : BasePlatformTestCase() {
    private val files = LinkedHashMap<String, RtFile>()

    private fun crate(vararg texts: Pair<String, String>) {
        myFixture.addFileToProject("app/BUILD.bazel", "rattle_binary(name = \"app\")")
        for ((path, text) in texts) files[path] = myFixture.addFileToProject("app/src/$path", text.trimIndent() + "\n") as RtFile
    }

    private fun move(from: String, to: String, vararg names: String) {
        val source = files.getValue(from)
        val items = source.items.filter { it is RtNamedElement && it.name in names }
        assertEquals(names.size, items.size)
        assertTrue(items.all(RattleMoveItemsHandler::isMovable))
        RattleItemMover(project, items, files.getValue(to)).run()
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        for ((path, file) in files) {
            val error = PsiTreeUtil.findChildOfType(file, PsiErrorElement::class.java)
            assertNull("$path: ${error?.errorDescription}\n${file.text}", error)
        }
    }

    private fun check(path: String, text: String) = assertEquals(path, text.trimIndent() + "\n", files.getValue(path).text)

    private fun refused(from: String, to: String, name: String, message: String) {
        val before = files.mapValues { it.value.text }
        try {
            move(from, to, name)
            fail("it went through:\n" + files.map { "// ${it.key}\n${it.value.text}" }.joinToString("\n"))
        } catch (refusal: RattleMoveRefusal) {
            assertTrue(refusal.message, message in refusal.message.orEmpty())
        }
        assertEquals(before, files.mapValues { it.value.text })
    }

    fun `test a function goes, and what called it by its bare name imports it`() {
        crate(
            "main.rt" to """
                mod tools;

                /// Adds one.
                fn bump(n: u8) -> u8 { n + 1 }

                fn main() {
                    bump(1);
                }
            """,
            "tools.rt" to "pub fn other() {}",
        )
        move("main.rt", "tools.rt", "bump")
        check(
            "main.rt",
            """
            use crate::tools::bump;

            mod tools;

            fn main() {
                bump(1);
            }
            """,
        )
        check(
            "tools.rt",
            """
            pub fn other() {}

            /// Adds one.
            pub(crate) fn bump(n: u8) -> u8 { n + 1 }
            """,
        )
    }

    fun `test paths and imports that named it name its new place`() {
        crate(
            "main.rt" to """
                mod shapes;
                mod tools;
                mod user;

                fn main() {
                    crate::shapes::area(2);
                    shapes::area(3);
                }
            """,
            "shapes.rt" to "pub fn area(side: u32) -> u32 { side * side }\n\npub fn other() {}",
            "tools.rt" to "",
            "user.rt" to """
                use crate::shapes::area;
                use crate::shapes::{area as size, other};
                use super::shapes::{area as one};

                fn f() -> u32 { area(1) + size(2) + one(3) }
            """,
        )
        move("shapes.rt", "tools.rt", "area")
        check(
            "main.rt",
            """
            mod shapes;
            mod tools;
            mod user;

            fn main() {
                crate::tools::area(2);
                crate::tools::area(3);
            }
            """,
        )
        check("shapes.rt", "pub fn other() {}")
        check("tools.rt", "pub fn area(side: u32) -> u32 { side * side }")
        check(
            "user.rt",
            """
            use crate::tools::area;
            use crate::shapes::{other};
            use crate::tools::area as size;
            use crate::tools::area as one;

            fn f() -> u32 { area(1) + size(2) + one(3) }
            """,
        )
    }

    fun `test what the moved code names is imported where it goes`() {
        crate(
            "main.rt" to """
                mod shapes;
                mod tools;
                mod units;
            """,
            "units.rt" to "pub struct Meter { pub value: u32 }\n\npub const SCALE: u32 = 10;",
            "shapes.rt" to """
                use crate::units::Meter;
                use super::units::SCALE;

                pub fn limit() -> u32 { 100 }

                pub fn area(side: Meter) -> u32 {
                    let wide = self::limit() + super::units::SCALE;
                    side.value * SCALE + limit() + wide
                }
            """,
            "tools.rt" to "use crate::units::Meter;",
        )
        move("shapes.rt", "tools.rt", "area")
        check(
            "tools.rt",
            """
            use crate::units::Meter;
            use crate::units::SCALE;
            use crate::shapes::limit;

            pub fn area(side: Meter) -> u32 {
                let wide = crate::shapes::limit() + crate::units::SCALE;
                side.value * SCALE + limit() + wide
            }
            """,
        )
        check(
            "shapes.rt",
            """
            use crate::units::Meter;
            use super::units::SCALE;

            pub fn limit() -> u32 { 100 }
            """,
        )
    }

    fun `test a struct takes its impls with it, and they name each other as before`() {
        crate(
            "main.rt" to "mod shapes;\nmod tools;\n\nfn main() { let s = shapes::Square::new(2); s.area(); }",
            "shapes.rt" to """
                pub struct Square { side: u32 }

                pub fn unrelated() {}

                impl Square {
                    pub fn new(side: u32) -> Square { Square { side } }

                    pub fn area(&self) -> u32 { self.side * self.side }
                }
            """,
            "tools.rt" to "",
        )
        move("shapes.rt", "tools.rt", "Square")
        check("main.rt", "mod shapes;\nmod tools;\n\nfn main() { let s = crate::tools::Square::new(2); s.area(); }")
        check("shapes.rt", "pub fn unrelated() {}")
        check(
            "tools.rt",
            """
            pub struct Square { side: u32 }

            impl Square {
                pub fn new(side: u32) -> Square { Square { side } }

                pub fn area(&self) -> u32 { self.side * self.side }
            }
            """,
        )
    }

    fun `test a struct and its impl that stand at the end of a file`() {
        crate(
            "main.rt" to "mod shapes;\nmod tools;",
            "shapes.rt" to "pub fn keep() {}\n\npub struct Dot;\n\nimpl Dot {\n    pub fn new() -> Dot { Dot }\n}",
            "tools.rt" to "",
        )
        move("shapes.rt", "tools.rt", "Dot")
        check("shapes.rt", "pub fn keep() {}")
        check("tools.rt", "pub struct Dot;\n\nimpl Dot {\n    pub fn new() -> Dot { Dot }\n}")
    }

    fun `test the import of what comes to the file goes`() {
        crate(
            "main.rt" to "mod shapes;\nmod tools;",
            "shapes.rt" to "pub fn area() -> u32 { 1 }\npub fn other() -> u32 { 2 }",
            "tools.rt" to "use crate::shapes::area;\nuse crate::shapes::{area as size, other};\n\nfn f() -> u32 { area() + other() }",
        )
        move("shapes.rt", "tools.rt", "area")
        check(
            "tools.rt",
            """
            use crate::shapes::{other};

            fn f() -> u32 { area() + other() }

            pub fn area() -> u32 { 1 }
            """,
        )
    }

    fun `test two that are moved together`() {
        crate(
            "main.rt" to "mod shapes;\nmod tools;\n\nuse shapes::{a, b};\n\nfn main() { a(); b(); }",
            "shapes.rt" to "pub fn a() { b() }\n\npub fn keep() {}\n\npub fn b() { crate::shapes::a() }",
            "tools.rt" to "",
        )
        move("shapes.rt", "tools.rt", "a", "b")
        check("main.rt", "mod shapes;\nmod tools;\n\nuse crate::tools::a;\nuse crate::tools::b;\n\nfn main() { a(); b(); }")
        check("shapes.rt", "pub fn keep() {}")
        check("tools.rt", "pub fn a() { b() }\n\npub fn b() { crate::tools::a() }")
    }

    fun `test no move of what uses a private thing of its module`() {
        crate(
            "main.rt" to "mod shapes;\nmod tools;",
            "shapes.rt" to "fn hidden() -> u32 { 1 }\n\npub fn area() -> u32 { hidden() }",
            "tools.rt" to "",
        )
        refused("shapes.rt", "tools.rt", "area", "uses 'hidden', which is private to app::shapes")
    }

    fun `test a private thing may go into a module of its module`() {
        crate(
            "main.rt" to "mod tools;\n\nfn hidden() -> u32 { 1 }\n\npub fn area() -> u32 { hidden() }",
            "tools.rt" to "",
        )
        move("main.rt", "tools.rt", "area")
        check("tools.rt", "use crate::hidden;\n\npub fn area() -> u32 { hidden() }")
    }

    fun `test no move while a private field is read by what stays`() {
        crate(
            "main.rt" to "mod shapes;\nmod tools;",
            "shapes.rt" to "pub struct Square { side: u32 }\n\nfn side(s: Square) -> u32 { s.side }",
            "tools.rt" to "",
        )
        refused("shapes.rt", "tools.rt", "Square", "'side' is private, and 'side' would no longer reach it")
    }

    fun `test no move onto a name that the file has`() {
        crate("main.rt" to "mod tools;\n\nfn area() {}", "tools.rt" to "fn area() {}")
        refused("main.rt", "tools.rt", "area", "tools.rt already has a function 'area'")
    }

    fun `test no move where a name means another thing`() {
        crate(
            "main.rt" to "mod tools;\n\npub fn helper() {}\n\nfn area() { helper() }",
            "tools.rt" to "fn helper() {}",
        )
        refused("main.rt", "tools.rt", "area", "'helper' means another thing in tools.rt")
    }

    fun `test no move of what the proofs name by its module`() {
        crate(
            "main.rt" to "mod shapes;\nmod tools;",
            "shapes.rt" to "pub fn area(n: u32) -> u32\n    ensures { result == n }\n{ n }",
            "tools.rt" to "",
        )
        myFixture.addFileToProject("app/proofs/Lib.antt", "def shapes-area-needs-proof : Nat := 1\n")
        refused("shapes.rt", "tools.rt", "area", "proofs/Lib.antt names 'shapes-area'")
    }

    fun `test F6 at a function's name moves it`() {
        crate("main.rt" to "mod tools;\n\nfn area() -> u32 { 1 }\n\nfn main() { area(); }", "tools.rt" to "")
        val source = files.getValue("main.rt")
        myFixture.configureFromExistingVirtualFile(source.virtualFile)
        val name = source.findElementAt(source.text.indexOf("area"))!!
        RattleMoveItemsHandler.targetInTests = { files.getValue("tools.rt") }
        try {
            assertTrue(RattleMoveItemsHandler().tryToMove(name, project, null, null, myFixture.editor))
        } finally {
            RattleMoveItemsHandler.targetInTests = null
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        check("main.rt", "use crate::tools::area;\n\nmod tools;\n\nfn main() { area(); }")
        check("tools.rt", "pub(crate) fn area() -> u32 { 1 }")
    }

    fun `test F6 at a name that means an item moves that item`() {
        crate("main.rt" to "mod tools;\n\nstruct Meter;\n\nfn take(m: Meter) {}", "tools.rt" to "")
        val source = files.getValue("main.rt")
        myFixture.configureFromExistingVirtualFile(source.virtualFile)
        val offset = source.text.indexOf("Meter)")
        val name = source.findElementAt(offset)!!
        RattleMoveItemsHandler.targetInTests = { files.getValue("tools.rt") }
        try {
            assertTrue(RattleMoveItemsHandler().tryToMove(name, project, null, source.findReferenceAt(offset), myFixture.editor))
        } finally {
            RattleMoveItemsHandler.targetInTests = null
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        check("main.rt", "use crate::tools::Meter;\n\nmod tools;\n\nfn take(m: Meter) {}")
        check("tools.rt", "pub(crate) struct Meter;")
    }

    fun `test what can be moved`() {
        crate("main.rt" to "mod tools;\n\nuse tools::x;\n\nfn f() { fn inner() {} }\n\nimpl A { fn m() {} }\n\nstruct A;", "tools.rt" to "pub fn x() {}")
        val items = files.getValue("main.rt").items
        assertEquals(
            listOf(true, false, true, true, true),
            items.map { RattleMoveItemsHandler().canMove(arrayOf(it), null, null) },
        )
        val inner = PsiTreeUtil.findChildrenOfType(files.getValue("main.rt"), RtItem::class.java).first { (it as? RtNamedElement)?.name == "inner" }
        assertFalse(RattleMoveItemsHandler.isMovable(inner))
    }

    fun `test a macro goes above what calls it`() {
        crate(
            "main.rt" to "mod tools;\n\n/// Twice the value.\nmacro_rules! twice { (${'$'}x:expr) => { ${'$'}x + ${'$'}x }; }\n\nfn keep() {}",
            "tools.rt" to "use crate::keep;\n\npub fn x() -> u8 { twice!(1) }",
        )
        move("main.rt", "tools.rt", "twice")
        check("main.rt", "mod tools;\n\nfn keep() {}")
        check("tools.rt", "use crate::keep;\n\n/// Twice the value.\nmacro_rules! twice { (${'$'}x:expr) => { ${'$'}x + ${'$'}x }; }\n\npub fn x() -> u8 { twice!(1) }")
    }

    fun `test an exported macro goes anywhere in its crate`() {
        crate(
            "main.rt" to "mod tools;\n\n#[macro_export]\nmacro_rules! one { () => { 1 }; }\n\nfn f() -> u8 { one!() }",
            "tools.rt" to "",
        )
        move("main.rt", "tools.rt", "one")
        check("main.rt", "mod tools;\n\nfn f() -> u8 { one!() }")
        check("tools.rt", "#[macro_export]\nmacro_rules! one { () => { 1 }; }")
    }

    fun `test no move of a macro away from its calls`() {
        crate(
            "main.rt" to "mod tools;\n\nmacro_rules! one { () => { 1 }; }\n\nfn f() -> u8 { one!() }",
            "tools.rt" to "pub fn x() {}",
        )
        refused("main.rt", "tools.rt", "one", "main.rt calls 'one!'")
    }

    fun `test a macro goes with the function that calls it`() {
        crate(
            "main.rt" to "mod tools;\n\nmacro_rules! one { () => { 1 }; }\n\nfn f() -> u8 { one!() }",
            "tools.rt" to "pub fn x() {}",
        )
        move("main.rt", "tools.rt", "one", "f")
        check("main.rt", "mod tools;")
        check("tools.rt", "macro_rules! one { () => { 1 }; }\n\npub fn x() {}\n\nfn f() -> u8 { one!() }")
    }

    private fun path(name: String): String = files.getValue(name).virtualFile.path.substringAfter("/app/src/")

    fun `test a module goes under another module, with its file`() {
        crate(
            "main.rt" to "mod shapes;\nmod tools;\n\nuse shapes::round::Circle;\n\nfn limit() -> u8 { 9 }\n\nfn f() -> u8 { shapes::round::area(Circle) + crate::shapes::round::SIZE }",
            "shapes.rt" to "pub mod round;\n\npub fn side() -> u8 { round::SIZE }",
            "shapes/round.rt" to "use super::side;\nuse super::super::tools::help;\n\npub struct Circle;\n\npub const SIZE: u8 = 1;\n\npub fn area(c: Circle) -> u8 { side() + help() + super::super::tools::help() }",
            "tools.rt" to "pub fn help() -> u8 { 1 }",
        )
        move("shapes.rt", "tools.rt", "round")
        check("shapes.rt", "use crate::tools::round;\n\npub fn side() -> u8 { round::SIZE }")
        check("tools.rt", "pub fn help() -> u8 { 1 }\n\npub mod round;")
        assertEquals("tools/round.rt", path("shapes/round.rt"))
        check(
            "shapes/round.rt",
            "use crate::shapes::side;\nuse crate::tools::help;\n\npub struct Circle;\n\npub const SIZE: u8 = 1;\n\npub fn area(c: Circle) -> u8 { side() + help() + crate::tools::help() }",
        )
        check("main.rt", "mod shapes;\nmod tools;\n\nuse crate::tools::round::Circle;\n\nfn limit() -> u8 { 9 }\n\nfn f() -> u8 { crate::tools::round::area(Circle) + crate::tools::round::SIZE }")
    }

    fun `test a module goes to the crate's root, with the modules below it`() {
        crate(
            "main.rt" to "mod shapes;\n\nfn f() -> u8 { shapes::round::inner::deep() }",
            "shapes.rt" to "pub mod round;",
            "shapes/round.rt" to "pub mod inner;\n\npub fn top() -> u8 { 1 }",
            "shapes/round/inner.rt" to "pub fn deep() -> u8 { super::top() }",
        )
        move("shapes.rt", "main.rt", "round")
        assertEquals("", files.getValue("shapes.rt").text)
        check("main.rt", "mod shapes;\n\nfn f() -> u8 { crate::round::inner::deep() }\n\npub mod round;")
        assertEquals("round.rt", path("shapes/round.rt"))
        assertEquals("round/inner.rt", path("shapes/round/inner.rt"))
        check("shapes/round/inner.rt", "pub fn deep() -> u8 { super::top() }")
    }

    fun `test no move of a module that uses what is private above it`() {
        crate(
            "main.rt" to "mod shapes;\nmod tools;",
            "shapes.rt" to "mod round;\n\nfn hidden() -> u8 { 1 }",
            "shapes/round.rt" to "pub fn area() -> u8 { super::hidden() }",
            "tools.rt" to "",
        )
        refused("shapes.rt", "tools.rt", "round", "'hidden', which is private to app::shapes")
    }

    fun `test no move of a module into itself or onto a file`() {
        crate(
            "main.rt" to "mod shapes;\nmod tools;",
            "shapes.rt" to "pub mod round;",
            "shapes/round.rt" to "pub mod inner;",
            "shapes/round/inner.rt" to "",
            "tools.rt" to "",
            "tools/round.rt" to "",
        )
        refused("shapes.rt", "shapes/round/inner.rt", "round", "is in the module 'round' itself")
        refused("shapes.rt", "tools.rt", "round", "already has 'round.rt'")
    }
}
