package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.inspections.RattleRustFileContractInspection
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/** Contracts and ghost code in the `.rs` files of a crate of Rattle. */
class RattleRustFileInspectionTest : BasePlatformTestCase() {
    private val build = "rattle_library(\n    name = \"shapes\",\n)\n"

    private fun marked(text: String) = "<error descr=\"${RattleRustFileContractInspection.MESSAGE}\">$text</error>"

    private fun check(path: String, text: String) {
        myFixture.enableInspections(RattleRustFileContractInspection())
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject(path, text).virtualFile)
        myFixture.checkHighlighting(true, false, false)
    }

    fun `test a clause in a file of the Rust dialect`() {
        myFixture.addFileToProject("shapes/BUILD.bazel", build)
        check("shapes/src/area.rs", "fn area(side: u8) -> u8 ${marked("requires { side < 9 }")} { side }\n")
    }

    fun `test ghost code in a file of the Rust dialect`() {
        myFixture.addFileToProject("shapes/BUILD.bazel", build)
        check(
            "shapes/src/area.rs",
            "struct Square { ${marked("ghost kept: { ℕ }")} }\n" +
                "fn level<${marked("level l")}>() {}\n" +
                "fn body() {\n    ${marked("prove!{ 0 ≡ 0 }")};\n    let double = |a: u8| -> u8 ${marked("ensures { result ≡ a }")} { a };\n}\n",
        )
    }

    fun `test code with no contract`() {
        myFixture.addFileToProject("shapes/BUILD.bazel", build)
        check(
            "shapes/src/area.rs",
            "// requires nothing\nstruct Square { ghost: u8, level: u8 }\n" +
                "fn requires(ensures: u8) -> u8 { let spec = ensures; spec }\n" +
                "fn all() { for x in \"abc\".chars() {} }\n",
        )
    }

    fun `test the words are names where the file reads so`() {
        myFixture.addFileToProject("shapes/BUILD.bazel", build)
        check(
            "shapes/src/area.rs",
            "mod ghost {\n    pub fn ensures(requires: u8) -> u8 {\n        let scale = |ghost: u8| requires * { ghost };\n" +
                "        scale(1)\n    }\n}\n",
        )
    }

    fun `test attributes that a file of the Rust dialect may not have`() {
        myFixture.addFileToProject("shapes/BUILD.bazel", build)
        check(
            "shapes/src/area.rs",
            "#![<error descr=\"${RattleRustFileContractInspection.DIALECT_MESSAGE}\">dialect</error>(Rust)]\n" +
                "#[${marked("total")}]\nfn area() {}\n#[inline]\nfn side() {}\n",
        )
    }

    fun `test a file of a crate of Rust is left alone`() {
        myFixture.addFileToProject("tool/BUILD.bazel", "rust_binary(\n    name = \"tool\",\n)\n")
        check("tool/src/main.rs", "fn area(side: u8) -> u8 requires { side < 9 } { side }\n")
    }

    fun `test a file beside a root of Rattle with no build file`() {
        myFixture.addFileToProject("src/lib.rt", "mod area;\n")
        check("src/area.rs", "fn area(side: u8) -> u8 ${marked("requires { side < 9 }")} { side }\n")
    }

    fun `test the fix renames the file and names the dialect`() {
        myFixture.addFileToProject("shapes/BUILD.bazel", build)
        myFixture.enableInspections(RattleRustFileContractInspection())
        val file = myFixture.addFileToProject(
            "shapes/src/area.rs", "// The area of a square.\n\nfn area(side: u8) -> u8 requires { side < 9 } { side }\n",
        ).virtualFile
        myFixture.configureFromExistingVirtualFile(file)
        val fix = myFixture.getAllQuickFixes().single { it.text == "Rename to '.rt' and add '#![dialect(Rust)]'" }
        myFixture.launchAction(fix)
        assertEquals("area.rt", file.name)
        assertEquals(
            "// The area of a square.\n#![dialect(Rust)]\n\nfn area(side: u8) -> u8 requires { side < 9 } { side }\n",
            com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(file)!!.text,
        )
    }

    /** The compiler's own test of this error: the same places, as `line:column`. */
    fun `test the places are the compiler's`() {
        val root = Corpus.root ?: return println("No corpus: skipped")
        val source = File(root, "rattle/tests/errors/dialect/rs_contracts.rs")
        val text = source.readText()
        val expected = Regex("""--> rs_contracts\.rs:(\d+):(\d+)""").findAll(File(source.path.removeSuffix(".rs") + ".stderr").readText())
            .map { it.groupValues[1] + ":" + it.groupValues[2] }.toList()
        val found = RattleRustFileContractInspection.contracts(project, text).map { (range, _) ->
            val before = text.substring(0, range.startOffset)
            "${before.count { it == '\n' } + 1}:${before.length - before.lastIndexOf('\n')}"
        }
        assertEquals(expected, found)
    }

    /** The `.rs` files that compile have nothing to mark. */
    fun `test the corpus has no contract in a file of the Rust dialect`() {
        val root = Corpus.root ?: return println("No corpus: skipped")
        val files = File(root, "rattle").walkTopDown()
            .onEnter { it.name != "third_party" && it.name != "errors" && it.name != "bootstrap" && it.name != "target" }
            .filter { it.isFile && it.extension == "rs" }.toList()
        val marked = files.filter { RattleRustFileContractInspection.contracts(project, it.readText()).isNotEmpty() }
        println("Contracts in .rs files: ${files.size} files, ${marked.size} with a contract")
        assertTrue(marked.take(10).toString(), marked.isEmpty())
    }
}
