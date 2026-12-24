package ai.dev.tools.rattle.tools

import ai.dev.tools.rattle.project.RtBuildFile
import ai.dev.tools.rattle.testutil.Corpus
import junit.framework.TestCase
import java.util.zip.GZIPInputStream

/**
 * The targets that the plugin runs are those that Bazel has. `bazel-query/targets.tsv.gz` is what
 * `bazel query //... --output=label_kind` (Bazel 9.3.1) says of the Rattle checkout of 2026-12-17: each
 * target of the rules for crates, with its kind. The build files of that checkout are read as the plugin
 * reads them, and every label that a run configuration would name has to be among Bazel's.
 */
class RattleBazelTargetsTest : TestCase() {
    private fun targets(): Map<String, String> {
        val stream = javaClass.getResourceAsStream("/bazel-query/targets.tsv.gz") ?: error("no list of targets")
        return GZIPInputStream(stream).bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() }.associate { line -> line.substringAfter('\t') to line.substringBefore('\t') }
        }
    }

    fun `test the list has the targets of the README`() {
        val targets = targets()
        assertEquals("_binary", targets["//tests/programs/cat:cat"])
        assertEquals("_dev", targets["//tests/programs/cat:cat.dev"])
        assertEquals("_dev", targets["//tests/programs/cat:cat.tests.dev"])
        assertEquals("_crate_test", targets["//tests/runner/stack:stack_test"])
        assertEquals("_library", targets["//library/std:std"])
    }

    fun `test the labels of the checkout's rules are Bazel's`() {
        val root = Corpus.root?.resolve("rattle") ?: return println("no corpus")
        val targets = targets()
        val packages = targets.keys.mapTo(HashSet()) { it.substringBefore(':') }
        var crates = 0
        var trials = 0
        var tests = 0
        val wrong = ArrayList<String>()
        for (build in root.walkTopDown().filter { it.name == "BUILD.bazel" }) {
            val folder = build.parentFile.relativeTo(root).path
            // A package that the query could not load says nothing.
            if ("//$folder" !in packages) continue
            for (rule in RtBuildFile.parse(build.readText())) {
                val label = "//$folder:${rule.name}"
                when (rule.kind) {
                    "rattle_library", "rattle_binary" -> {
                        crates++
                        val kind = targets[label]
                        if (kind == null || (rule.kind == "rattle_library") != (kind == "_library")) wrong += "$label is ${kind ?: "not there"}"
                        // The trial of the crate and of its tests: there for both, or for neither.
                        for (trial in listOf(RattleLabels.dev(label), RattleLabels.dev("$label.tests"))) {
                            val has = targets[trial] == "_dev"
                            if (has != rule.hasDev) wrong += "$trial: Bazel ${if (has) "has" else "lacks"} it"
                            if (has) trials++
                        }
                    }
                    "rattle_test" -> {
                        tests++
                        if (targets[label] != "_crate_test") wrong += "$label is ${targets[label] ?: "not there"}"
                    }
                }
            }
        }
        println("Bazel's targets: $crates crates, $trials trials, $tests tests")
        assertEquals(emptyList<String>(), wrong)
        assertTrue(crates > 900 && trials > 1800 && tests > 60)
    }
}
