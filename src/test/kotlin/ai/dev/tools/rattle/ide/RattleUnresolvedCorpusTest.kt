package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttUseDecl
import ai.dev.tools.rattle.ide.inspections.AnttUnresolvedImportInspection
import ai.dev.tools.rattle.ide.inspections.RattleMissingModuleFileInspection
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiFile
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * The inspections of unknown names over code that the checker and the compiler accept, laid out as it
 * is on disk: AnTT's own library, and two of Rattle's crates with their specs and proofs.
 */
class RattleUnresolvedCorpusTest : BasePlatformTestCase() {
    private fun add(from: File, to: String, extensions: Set<String>): List<PsiFile> =
        from.walkTopDown().filter { it.isFile && (it.extension in extensions || it.name == "antt-project.json" || it.name == "BUILD.bazel") }
            .sortedBy { it.path }
            .map { myFixture.addFileToProject("$to/${it.relativeTo(from).path}", it.readText()) }
            .toList()

    private fun problems(tool: LocalInspectionTool, files: List<PsiFile>): List<String> {
        val manager = InspectionManager.getInstance(project)
        val found = ArrayList<String>()
        for (file in files) {
            val holder = ProblemsHolder(manager, file, false)
            val visitor = tool.buildVisitor(holder, false)
            SyntaxTraverser.psiTraverser(file).forEach { it.accept(visitor) }
            holder.results.mapTo(found) { "${file.virtualFile.path.removePrefix("/src/")}: ${it.descriptionTemplate}" }
        }
        return found
    }

    fun `test Rattle's crates have little that is unused or named oddly`() {
        val library = Corpus.root?.resolve("rattle/library")?.takeIf { it.isDirectory } ?: return println("No corpus: skipped")
        val files = ArrayList<PsiFile>()
        for (crate in listOf("alloc", "heap", "core")) files += add(library.resolve(crate), "library/$crate", setOf("rt"))
        val rattle = files.filterIsInstance<RtFile>()
        for ((tool, allowed) in listOf(
            ai.dev.tools.rattle.ide.inspections.RattleUnusedVariableInspection() to LIMITS[0],
            ai.dev.tools.rattle.ide.inspections.RattleUnusedImportInspection() to LIMITS[1],
            ai.dev.tools.rattle.ide.inspections.RattleNamingInspection() to LIMITS[2],
        )) {
            val found = problems(tool, rattle)
            println("${tool.javaClass.simpleName}: ${rattle.size} files, ${found.size} problems")
            found.take(40).forEach { println("  $it") }
            assertTrue("${tool.javaClass.simpleName}: ${found.size} > $allowed: ${found.take(5)}", found.size <= allowed)
        }
    }

    fun `test Rattle's crates fit the inspections of types`() {
        val library = Corpus.root?.resolve("rattle/library")?.takeIf { it.isDirectory } ?: return println("No corpus: skipped")
        val files = ArrayList<PsiFile>()
        for (crate in listOf("alloc", "heap", "core")) files += add(library.resolve(crate), "library/$crate", setOf("rt"))
        val rattle = files.filterIsInstance<RtFile>()
        for (tool in listOf(
            ai.dev.tools.rattle.ide.inspections.RattleArgumentCountInspection(),
            ai.dev.tools.rattle.ide.inspections.RattleUnknownFieldInspection(),
            ai.dev.tools.rattle.ide.inspections.RattleLinearValueInspection(),
        )) {
            val started = System.currentTimeMillis()
            val found = problems(tool, rattle)
            println("${tool.javaClass.simpleName}: ${rattle.size} files, ${found.size} problems in ${System.currentTimeMillis() - started} ms")
            found.take(40).forEach { println("  $it") }
            assertEquals("${tool.javaClass.simpleName}: ${found.take(5)}", 0, found.size)
        }
    }

    /** The compiler and its tools are Rattle code that builds, so no value of theirs is left unused. */
    fun `test the compiler's own code leaves no linear value`() {
        val root = Corpus.root?.resolve("rattle")?.takeIf { it.isDirectory } ?: return println("No corpus: skipped")
        val files = ArrayList<PsiFile>()
        for (part in listOf("compiler", "tools")) {
            // The compiler's tests hold code that it refuses.
            files += root.resolve(part).walkTopDown().onEnter { it.name != "tests" }
                .filter { it.isFile && it.extension == "rt" }.sortedBy { it.path }
                .map { myFixture.addFileToProject("$part/${it.relativeTo(root.resolve(part)).path}", it.readText()) }
        }
        val rattle = files.filterIsInstance<RtFile>()
        val started = System.currentTimeMillis()
        val found = problems(ai.dev.tools.rattle.ide.inspections.RattleLinearValueInspection(), rattle)
        println("RattleLinearValueInspection on the compiler: ${rattle.size} files, ${found.size} problems in ${System.currentTimeMillis() - started} ms")
        found.take(40).forEach { println("  $it") }
        assertTrue(rattle.size > 500)
        assertEquals(found.take(5).toString(), 0, found.size)
    }

    /** The compiler refuses a file with a forbidden character, so the code that it accepts has none. */
    fun `test Rattle's code has no forbidden character`() {
        val sources = Corpus.rattleFiles
        if (sources.isEmpty()) return println("No corpus: skipped")
        val found = ArrayList<String>()
        for (source in sources) {
            val text = source.readText().replace("\r\n", "\n")
            val at = text.indexOfFirst { ai.dev.tools.rattle.ide.inspections.RattleForbiddenCharacterInspection.isForbidden(it) }
            if (at >= 0) found += "${Corpus.relative(source)}: U+%04X".format(text[at].code)
        }
        println("Forbidden characters: ${sources.size} files, ${found.size} with one: ${found.take(20)}")
        // The compiler's own tests of this rule hold such characters on purpose.
        assertTrue(found.toString(), found.all { "/tests/" in it || "test" in it.substringAfterLast('/') })
    }

    fun `test AnTT's library has no unknown imports`() {
        val library = Corpus.root?.resolve("antt/lib")?.takeIf { it.isDirectory } ?: return println("No corpus: skipped")
        val files = add(library, "lib", setOf("antt")).filterIsInstance<AnttFile>()
        val uses = files.sumOf { PsiTreeUtil.findChildrenOfType(it, AnttUseDecl::class.java).size }
        val found = problems(AnttUnresolvedImportInspection(), files)
        println("Unknown imports in AnTT's library: ${files.size} files, $uses use lines, ${found.size} problems")
        found.take(20).forEach { println("  $it") }
        assertTrue(files.size > 100 && uses > 500)
        assertEquals(found.take(5).toString(), 0, found.size)
        val lost = problems(ai.dev.tools.rattle.ide.inspections.AnttMissingModuleFileInspection(), files)
        println("AnTT modules without files in AnTT's library: ${lost.size} problems")
        lost.take(20).forEach { println("  $it") }
        assertEquals(lost.take(5).toString(), 0, lost.size)
    }

    fun `test Rattle's crates have no unknown imports and no lost modules`() {
        val library = Corpus.root?.resolve("rattle/library")?.takeIf { it.isDirectory } ?: return println("No corpus: skipped")
        val files = ArrayList<PsiFile>()
        for (crate in listOf("alloc", "heap", "core")) files += add(library.resolve(crate), "library/$crate", setOf("rt", "rs", "antt"))
        val rattle = files.filterIsInstance<RtFile>()
        val modules = rattle.sumOf { PsiTreeUtil.findChildrenOfType(it, RtModDecl::class.java).size }
        val lost = problems(RattleMissingModuleFileInspection(), rattle)
        println("Modules without files: ${rattle.size} files, $modules mod lines, ${lost.size} problems")
        lost.take(20).forEach { println("  $it") }
        assertTrue(rattle.size > 300 && modules > 300)
        assertEquals(lost.take(5).toString(), 0, lost.size)

        val unknown = problems(AnttUnresolvedImportInspection(), files.filter { it is RtFile || it is AnttFile })
        println("Unknown imports in Rattle's crates: ${files.size} files, ${unknown.size} problems")
        unknown.take(20).forEach { println("  $it") }
        assertEquals(unknown.take(5).toString(), 0, unknown.size)
        val noFile = problems(ai.dev.tools.rattle.ide.inspections.AnttMissingModuleFileInspection(), files.filterIsInstance<AnttFile>())
        println("AnTT modules without files in Rattle's crates: ${noFile.size} problems")
        noFile.take(20).forEach { println("  $it") }
        assertEquals(noFile.take(5).toString(), 0, noFile.size)
    }

    private companion object {
        /** How many reports each may make in the three crates: unused variables, unused imports, names. */
        // The three imports are unused indeed: `LaneCount` and `Simd` in alloc's intrinsics.rt, `Slot` in vec/extending.rt.
        val LIMITS = listOf(0, 3, 0)
    }
}
