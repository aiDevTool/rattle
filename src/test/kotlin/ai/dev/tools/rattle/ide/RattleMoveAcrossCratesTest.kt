package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.refactoring.RattleItemMover
import ai.dev.tools.rattle.ide.refactoring.RattleMoveRefusal
import ai.dev.tools.rattle.project.RtBuildFile
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtNamedElement
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Move to a file of another crate: what is named across the two is `pub`, and the build files follow. */
class RattleMoveAcrossCratesTest : BasePlatformTestCase() {
    private val files = LinkedHashMap<String, PsiFile>()

    private fun add(path: String, text: String) {
        files[path] = myFixture.addFileToProject(path, text.trimIndent() + "\n")
    }

    private fun crates(app: String, lib: String, appDeps: String = "\n    deps = [\n        \"//money\",\n    ],", libDeps: String = "") {
        add("MODULE.bazel", "module(name = \"mine\")")
        add("app/BUILD.bazel", "rattle_binary(\n    name = \"app\",$appDeps\n)")
        add("lib/BUILD.bazel", "rattle_library(\n    name = \"lib\",$libDeps\n)")
        add("money/BUILD.bazel", "rattle_library(\n    name = \"money\",\n)")
        add("money/src/lib.rt", "pub struct Coin;")
        add("app/src/main.rt", app)
        add("lib/src/lib.rt", lib)
    }

    private fun move(vararg names: String, from: String = "app/src/main.rt", to: String = "lib/src/lib.rt") {
        val source = files.getValue(from) as RtFile
        val items = source.items.filter { it is RtNamedElement && it.name in names }
        assertEquals(names.size, items.size)
        RattleItemMover(project, items, files.getValue(to) as RtFile).run()
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        for ((path, file) in files) {
            val error = PsiTreeUtil.findChildOfType(file, PsiErrorElement::class.java)
            assertNull("$path: ${error?.errorDescription}\n${file.text}", error)
        }
    }

    private fun check(path: String, text: String) = assertEquals(path, text.trimIndent() + "\n", files.getValue(path).text)

    private fun refused(name: String, message: String) {
        val before = files.mapValues { it.value.text }
        try {
            move(name)
            fail("it went through:\n" + files.map { "// ${it.key}\n${it.value.text}" }.joinToString("\n"))
        } catch (refusal: RattleMoveRefusal) {
            assertTrue(refusal.message, message in refusal.message.orEmpty())
        }
        assertEquals(before, files.mapValues { it.value.text })
    }

    fun `test a function goes to another crate, which the old one now names`() {
        crates(
            """
            fn bump(n: u8) -> u8 { n + 1 }

            fn main() {
                bump(1);
            }
            """,
            "pub fn other() {}",
        )
        move("bump")
        check(
            "app/src/main.rt",
            """
            use lib::bump;

            fn main() {
                bump(1);
            }
            """,
        )
        check(
            "lib/src/lib.rt",
            """
            pub fn other() {}

            pub fn bump(n: u8) -> u8 { n + 1 }
            """,
        )
        check("app/BUILD.bazel", "rattle_binary(\n    name = \"app\",\n    deps = [\n        \"//lib\",\n        \"//money\",\n    ],\n)")
        check("lib/BUILD.bazel", "rattle_library(\n    name = \"lib\",\n)")
    }

    fun `test what was seen in its crate alone is seen from the other`() {
        crates(
            """
            pub(crate) struct Meter { pub(crate) n: u8 }

            impl Meter {
                pub fn new() -> Meter { Meter { n: 0 } }
            }

            fn main() {
                Meter::new();
            }
            """,
            "",
            appDeps = "",
        )
        move("Meter")
        check(
            "lib/src/lib.rt",
            """
            pub struct Meter { pub(crate) n: u8 }

            impl Meter {
                pub fn new() -> Meter { Meter { n: 0 } }
            }
            """,
        )
        check("app/BUILD.bazel", "rattle_binary(\n    name = \"app\",\n    deps = [\"//lib\"],\n)")
    }

    fun `test the new crate gets what the moved code names`() {
        crates(
            """
            use money::Coin;

            pub fn rate() -> u8 { 2 }

            fn pay(coin: Coin) -> u8 { crate::rate() }

            fn main() {}
            """,
            "",
        )
        move("pay")
        check(
            "lib/src/lib.rt",
            """
            use money::Coin;

            fn pay(coin: Coin) -> u8 { app::rate() }
            """,
        )
        check("lib/BUILD.bazel", "rattle_library(\n    name = \"lib\",\n    deps = [\"//app\", \"//money\"],\n)")
        check("app/BUILD.bazel", "rattle_binary(\n    name = \"app\",\n    deps = [\n        \"//money\",\n    ],\n)")
    }

    fun `test two crates that would need each other`() {
        crates(
            """
            pub fn rate() -> u8 { 2 }

            fn pay() -> u8 { rate() }

            fn main() {
                pay();
            }
            """,
            "",
        )
        refused("pay", "which needs it")
    }

    fun `test a crate that the new one is named by already`() {
        crates(
            """
            fn bump(n: u8) -> u8 { n + 1 }

            fn main() {
                bump(1);
            }
            """,
            "",
            libDeps = "\n    deps = [\"//app\"],",
        )
        refused("bump", "The crate 'app' would need 'lib', which needs it")
    }

    fun `test what is not pub in the old crate`() {
        crates(
            """
            pub(crate) fn rate() -> u8 { 2 }

            fn pay() -> u8 { rate() }

            fn main() {}
            """,
            "",
        )
        refused("pay", "'rate', which is not 'pub'")
    }

    fun `test a member that only its crate sees`() {
        crates(
            """
            pub struct Meter { pub(crate) n: u8 }

            fn main(m: Meter) {
                m.n;
            }
            """,
            "",
        )
        refused("Meter", "'n' is private")
    }

    fun `test a macro stays in its crate`() {
        crates("macro_rules! one { () => { 1 }; }\n\nfn main() {}", "")
        refused("one", "A macro can't go to another crate")
    }

    // The build file

    private fun withDep(text: String, label: String): String {
        val (at, added) = RtBuildFile.withDep(text, "app", label) ?: return "?"
        return text.substring(0, at) + added + text.substring(at)
    }

    fun `test a label goes into a list in its order`() {
        val lines = "rattle_binary(\n    name = \"app\",\n    deps = [\n        \":near\",\n        \"//b\",\n        \"@rattle//library/std\",\n    ],\n)\n"
        assertEquals(lines.replace("        \"//b\",\n", "        \"//a\",\n        \"//b\",\n"), withDep(lines, "//a"))
        assertEquals(lines.replace("        \"@rattle", "        \"//c\",\n        \"@rattle"), withDep(lines, "//c"))
        assertEquals(lines.replace("    ],", "        \"@z//z\",\n    ],"), withDep(lines, "@z//z"))
        assertEquals("rattle_binary(name = \"other\")\nrattle_binary(\n    name = \"app\",\n    deps = [\"//a\", \"//b\"],\n)\n", withDep("rattle_binary(name = \"other\")\nrattle_binary(\n    name = \"app\",\n    deps = [\"//b\"],\n)\n", "//a"))
        assertEquals("rattle_binary(\n    name = \"app\",\n    deps = [\"//b\", \"//c\"],\n)\n", withDep("rattle_binary(\n    name = \"app\",\n    deps = [\"//b\"],\n)\n", "//c"))
        assertEquals("rattle_binary(\n    name = \"app\",\n    deps = [\"//a\"],\n)\n", withDep("rattle_binary(\n    name = \"app\",\n    deps = [],\n)\n", "//a"))
        assertEquals("?", withDep("rattle_binary(\n    name = \"app\",\n    deps = COMMON + [\"//b\"],\n)\n", "//a"))
        assertEquals("?", withDep("rattle_binary(\n    name = \"other\",\n)\n", "//a"))
    }
}
