package ai.dev.tools.rattle.tools

import ai.dev.tools.rattle.psi.RtFunction
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jdom.Element

class RattleRunConfigurationTest : BasePlatformTestCase() {
    private fun configuration(): RattleRunConfiguration =
        RattleRunConfigurationType().createTemplateConfiguration(project) as RattleRunConfiguration

    private fun addCrate() {
        myFixture.addFileToProject("MODULE.bazel", "module(name = \"mine\")")
        myFixture.addFileToProject(
            "apps/bank/BUILD.bazel",
            """
            load("@rattle//bazel:rules.bzl", "rattle_binary", "rattle_test")

            rattle_binary(
                name = "bank",
                deps = ["@rattle//library/std", "//libs/money"],
            )

            rattle_test(
                name = "bank_test",
                crate = ":bank",
            )
            """.trimIndent(),
        )
        myFixture.addFileToProject("libs/money/BUILD.bazel", "rattle_library(name = \"money\", deps = [\"@rattle//library/core\"])")
        myFixture.addFileToProject("libs/money/src/lib.rt", "pub fn cents() -> u8 { 1 }")
    }

    fun testWordsOfEachCommand() {
        val it = configuration()
        it.target = "//apps/bank"
        it.command = RattleCommand.BUILD
        it.options = "--keep_going"
        assertEquals(listOf("bazel", "build", "--keep_going", "//apps/bank"), it.words("bazel"))
        it.command = RattleCommand.RUN
        it.arguments = "in.txt \"two words\""
        assertEquals(listOf("bazel", "run", "--keep_going", "//apps/bank", "--", "in.txt", "two words"), it.words("bazel"))
        it.command = RattleCommand.TEST
        it.target = "//apps/bank:bank_test"
        assertEquals(listOf("bazel", "test", "--keep_going", "//apps/bank:bank_test"), it.words("bazel"))
        it.command = RattleCommand.DEV
        it.target = "//apps/bank"
        it.options = ""
        it.arguments = ""
        assertEquals(listOf("bazel", "run", "//apps/bank:bank.dev"), it.words("bazel"))
        it.only = "accounts-impl-Account-deposit"
        assertEquals(listOf("bazel", "run", "//apps/bank:bank.dev", "--", "--only", "accounts-impl-Account-deposit"), it.words("bazel"))
        assertEquals("Check accounts-impl-Account-deposit", it.suggestedName())
    }

    fun testLabels() {
        assertEquals("//a/b", RattleLabels.short("//a/b:b"))
        assertEquals("//a/b:c", RattleLabels.short("//a/b:c"))
        assertEquals("//a/b:b.dev", RattleLabels.dev("//a/b"))
        assertEquals("//a/b:c.tests.dev", RattleLabels.dev("//a/b:c.tests"))
        assertEquals("@rattle//library/std:std.dev", RattleLabels.dev("@rattle//library/std"))
    }

    fun testUnprovedBuildListsTheCratesBelow() {
        addCrate()
        myFixture.addFileToProject("apps/bank/src/main.rt", "fn main() {}")
        val root = myFixture.findFileInTempDir("MODULE.bazel").parent
        val words = RattleUnproved.words(root, null, "//apps/bank", listOf("-O3"))
        assertEquals(
            listOf(
                "build", "--unproved", "--crate-name", "bank", "--output", "build/bank", "-O3",
                "--library-crates", "core,os,access,heap,global,alloc,std",
                "core=bazel-bin/library/core/core.rti", "os=bazel-bin/library/os/os.rti", "access=bazel-bin/library/access/access.rti",
                "heap=bazel-bin/library/heap/heap.rti", "global=bazel-bin/library/global/global.rti",
                "alloc=bazel-bin/library/alloc/alloc.rti", "std=bazel-bin/library/std/std.rti",
                "money=libs/money/src/lib.rt,core", "bank=apps/bank/src/main.rt,std,money",
            ),
            words,
        )
    }

    fun testStateIsKept() {
        val it = configuration()
        it.command = RattleCommand.TEST
        it.target = "//a:t"
        it.only = "f"
        it.options = "-c opt"
        it.arguments = "x"
        it.workingDirectory = "/w"
        val element = Element("configuration")
        it.writeExternal(element)
        val read = configuration()
        read.readExternal(element)
        assertEquals(listOf(RattleCommand.TEST, "//a:t", "f", "-c opt", "x", "/w"), listOf(read.command, read.target, read.only, read.options, read.arguments, read.workingDirectory))
    }

    private fun function(name: String): RtFunction =
        PsiTreeUtil.findChildrenOfType(myFixture.file, RtFunction::class.java).first { it.name == name }

    private fun produced(name: String): List<RattleRunConfiguration> =
        ConfigurationContext(function(name).nameIdentifier!!).configurationsFromContext.orEmpty()
            .mapNotNull { it.configuration as? RattleRunConfiguration }

    fun testMainRunsAndIsChecked() {
        addCrate()
        myFixture.configureFromTempProjectFile(myFixture.addFileToProject("apps/bank/src/main.rt", "fn main() {}\nfn helper() {}\n").virtualFile.path.removePrefix("/src/"))
        val found = produced("main")
        assertEquals(setOf("Run //apps/bank", "Check main"), found.map { it.name }.toSet())
        val run = found.first { it.command == RattleCommand.RUN }
        assertEquals("//apps/bank", run.target)
        assertTrue(run.workingDirectory.endsWith("/src") || run.workingDirectory.isNotEmpty())
        val check = found.first { it.command == RattleCommand.DEV }
        assertEquals(listOf("bazel", "run", "//apps/bank:bank.dev", "--", "--only", "main"), check.words("bazel"))
        assertEquals(listOf("Check helper"), produced("helper").map { it.name })
    }

    fun testATestRunsItsCratesTests() {
        addCrate()
        myFixture.configureFromTempProjectFile(
            myFixture.addFileToProject("apps/bank/src/main.rt", "fn main() {}\nmod checks {\n    #[test]\n    fn adds() {}\n}\n").virtualFile.path.removePrefix("/src/"),
        )
        val found = produced("adds")
        val test = found.first { it.command == RattleCommand.TEST }
        assertEquals(listOf("bazel", "test", "--test_output=errors", "//apps/bank:bank_test"), test.words("bazel"))
        val check = found.first { it.command == RattleCommand.DEV }
        assertEquals(listOf("bazel", "run", "//apps/bank:bank.tests.dev", "--", "--only", "checks-adds"), check.words("bazel"))
    }

    fun testGutterArrows() {
        addCrate()
        myFixture.configureFromTempProjectFile(
            myFixture.addFileToProject("apps/bank/src/main.rt", "fn main() {}\nfn helper() {}\n#[test]\nfn adds() {}\n").virtualFile.path.removePrefix("/src/"),
        )
        val contributor = RattleRunLineMarkerContributor()
        fun info(name: String): RunLineMarkerContributor.Info? = contributor.getInfo(function(name).nameIdentifier!!)
        assertNotNull(info("main"))
        assertNotNull(info("adds"))
        assertNull(info("helper"))
    }

    fun testRulesOfABuildFile() {
        addCrate()
        val file = myFixture.findFileInTempDir("apps/bank/BUILD.bazel")
        val text = String(file.contentsToByteArray(), Charsets.UTF_8)
        val binary = RattleRunTargets.ofRule(file, text, text.indexOf("name = \"bank\""))
        assertEquals(listOf(RattleCommand.DEV, RattleCommand.RUN, RattleCommand.BUILD), binary.map { it.command })
        assertEquals(setOf("//apps/bank"), binary.map { it.target }.toSet())
        val test = RattleRunTargets.ofRule(file, text, text.indexOf("crate = "))
        assertEquals(listOf(RattleRunTarget(RattleCommand.TEST, "//apps/bank:bank_test", "", binary[0].workingDirectory)), test)
        assertEquals(emptyList<RattleRunTarget>(), RattleRunTargets.ofRule(file, text, 0))
    }
}

class RattleToolchainTest : BasePlatformTestCase() {
    override fun tearDown() {
        try {
            RattleToolchain.of(project).loadState(RattleToolchain.Paths())
        } finally {
            super.tearDown()
        }
    }

    fun testAToolThatIsSetIsTakenOnlyIfItCanRun() {
        val toolchain = RattleToolchain.of(project)
        val folder = com.intellij.openapi.util.io.FileUtil.createTempDirectory("rattle-tools", null, true)
        val tool = java.io.File(folder, "antt").apply { writeText("#!/bin/sh\n") }
        toolchain.settings.antt = tool.path
        assertNull(toolchain.antt())
        tool.setExecutable(true)
        assertEquals(tool, toolchain.antt())
        toolchain.settings.antt = java.io.File(folder, "none").path
        assertNull(toolchain.antt())
    }

    fun testToolsOfACheckout() {
        val toolchain = RattleToolchain.of(project)
        val checkout = com.intellij.openapi.util.io.FileUtil.createTempDirectory("rattle-checkout", null, true)
        assertFalse(RattleToolchain.isCheckout(checkout))
        java.io.File(checkout, "rattle/library/core").mkdirs()
        java.io.File(checkout, "antt/target/release").mkdirs()
        java.io.File(checkout, "rattle/build").mkdirs()
        assertTrue(RattleToolchain.isCheckout(checkout))
        val rattle = java.io.File(checkout, "rattle/build/rattle").apply { writeText(""); setExecutable(true) }
        val antt = java.io.File(checkout, "antt/target/release/antt").apply { writeText(""); setExecutable(true) }
        toolchain.settings.sources = checkout.path
        assertEquals(checkout, toolchain.sources())
        // A tool on PATH comes first, so these hold where the machine has none.
        if (RattleToolchain.onPath("rattle") == null) assertEquals(rattle, toolchain.rattle())
        if (RattleToolchain.onPath("antt") == null) assertEquals(antt, toolchain.antt())
    }

    fun testWhatAConfigurationLacks() {
        val configuration = RattleRunConfigurationType().createTemplateConfiguration(project) as RattleRunConfiguration
        fun refusal(): String? = try {
            configuration.checkConfiguration()
            null
        } catch (error: com.intellij.execution.configurations.RuntimeConfigurationException) {
            error.message
        }
        assertEquals("No target is given, such as //tests/programs/cat", refusal())
        configuration.target = "cat"
        assertEquals("'cat' is no label like //PACKAGE:NAME", refusal())
        configuration.target = "//tests/programs/cat"
        configuration.command = RattleCommand.UNPROVED
        RattleToolchain.of(project).settings.rattle = "/nowhere/rattle"
        assertEquals("The compiler isn't found: give its path in Settings | Languages & Frameworks | Rattle", refusal())
    }

    fun testNoTrialWhereBazelHasNone() {
        myFixture.addFileToProject("MODULE.bazel", "module(name = \"mine\")")
        val text = """
            rattle_binary(
                name = "depth",
                proved = False,
                deps = ["//libs/money"],
            )

            rattle_binary(
                name = "depth.proved",
                tags = ["manual"],
            )

            rattle_library(
                name = "shapes",
                proved = True,
                sliced = False,
            )
        """.trimIndent()
        val file = myFixture.addFileToProject("tools/depth/BUILD.bazel", text).virtualFile
        fun commands(name: String) = RattleRunTargets.ofRule(file, text, text.indexOf("name = \"$name\"")).map { it.command }
        assertEquals(listOf(RattleCommand.RUN, RattleCommand.BUILD), commands("depth"))
        assertEquals(listOf(RattleCommand.RUN, RattleCommand.BUILD), commands("depth.proved"))
        assertEquals(listOf(RattleCommand.DEV, RattleCommand.BUILD), commands("shapes"))
        // A name that is put together is no rule to run.
        val made = "rattle_library(\n    name = mode + \"_library\",\n)\nrattle_binary(\n    name = \"relay.\" + name,\n)\n"
        assertEquals(emptyList<ai.dev.tools.rattle.project.RtBuildFile.Rule>(), ai.dev.tools.rattle.project.RtBuildFile.parse(made))
    }
}
