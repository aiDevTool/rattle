package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.refactoring.RattleItemMover
import ai.dev.tools.rattle.ide.refactoring.RattleMoveItemsHandler
import ai.dev.tools.rattle.ide.refactoring.RattleMoveRefusal
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * Move over crates of Rattle's own library: wherever it goes through, every file is still read with no
 * error, and no name that meant something has stopped meaning it.
 */
class RattleMoveCorpusTest : BasePlatformTestCase() {
    private fun unresolved(files: Collection<RtFile>): Int = files.sumOf { file ->
        PsiTreeUtil.findChildrenOfType(file, RtPath::class.java).count { it.reference?.resolve() == null }
    }

    fun `test what a move leaves is still Rattle, and its names still mean something`() {
        val root = Corpus.root ?: return println("No corpus: skipped")
        var moves = 0
        var refusals = 0
        val reasons = HashMap<String, Int>()
        val broken = ArrayList<String>()
        val started = System.currentTimeMillis()
        for (crate in listOf("os", "arena", "heap")) {
            val folder = File(root, "rattle/library/$crate")
            val sources = File(folder, "src").walkTopDown().filter { it.isFile && it.extension == "rt" }.sortedBy { it.path }.toList()
            if (sources.isEmpty()) continue
            File(folder, "BUILD.bazel").takeIf { it.isFile }?.let { myFixture.addFileToProject("$crate/BUILD.bazel", it.readText()) }
            val files = sources.map { myFixture.addFileToProject("$crate/src/" + it.relativeTo(File(folder, "src")).path, it.readText()) as RtFile }
                .filter { PsiTreeUtil.findChildOfType(it, PsiErrorElement::class.java) == null }
            val texts = files.associateWith { it.text }
            val folders = files.associateWith { it.virtualFile.parent.path }
            val before = unresolved(files)
            for ((index, source) in files.withIndex()) {
                val names = source.items.filter { RattleMoveItemsHandler.isMovable(it) && it !is RtImplItem }.mapNotNull { (it as RtNamedElement).name }
                    .distinct().filterIndexed { i, _ -> i % 3 == 0 }.take(4)
                for ((turn, name) in names.withIndex()) {
                    val target = files[(index + 1 + turn) % files.size]
                    if (target == source) continue
                    val where = "$crate/${source.name} '$name' → ${target.name}"
                    try {
                        val items = source.items.filter { it is RtNamedElement && it.name == name && RattleMoveItemsHandler.isMovable(it) }.take(1)
                        RattleItemMover(project, items, target).run()
                        PsiDocumentManager.getInstance(project).commitAllDocuments()
                        moves++
                        val error = files.firstNotNullOfOrNull { PsiTreeUtil.findChildOfType(it, PsiErrorElement::class.java) }
                        if (error != null) {
                            val text = error.containingFile.text
                            val at = error.textRange.startOffset
                            broken += "$where: ${error.containingFile.name} is no longer read: ${error.errorDescription} at …" +
                                text.substring((at - 60).coerceAtLeast(0), (at + 40).coerceAtMost(text.length)).replace("\n", "⏎") + "…"
                        } else {
                            val after = unresolved(files)
                            if (after > before) {
                                val lost = files.flatMap { file ->
                                    PsiTreeUtil.findChildrenOfType(file, RtPath::class.java).filter { it.reference?.resolve() == null }.map { "${file.name}: ${it.text}" }
                                }
                                broken += "$where: ${after - before} names mean nothing now, among ${lost.takeLast(60).distinct().take(12)}"
                            }
                            if (target.items.none { it is RtNamedElement && it.name == name }) broken += "$where: it did not arrive"
                        }
                    } catch (refusal: RattleMoveRefusal) {
                        refusals++
                        reasons.merge(refusal.message.orEmpty().replace(Regex("'[^']*'"), "'…'").replace(Regex("\\S+\\.rt"), "FILE").take(70), 1, Int::plus)
                        if (files.any { PsiDocumentManager.getInstance(project).getDocument(it)!!.text != texts[it] }) broken += "$where: refused, but the text changed"
                    } catch (failure: Throwable) {
                        broken += "$where: ${failure.javaClass.simpleName} ${failure.message?.take(160)}"
                    }
                    WriteCommandAction.runWriteCommandAction(project) {
                        // A module's files go back to where they were.
                        for (file in files) {
                            val virtual = file.virtualFile
                            if (virtual.parent.path == folders[file]) continue
                            val home = com.intellij.openapi.vfs.VfsUtil.createDirectoryIfMissing(virtual.fileSystem, folders.getValue(file))!!
                            val emptied = virtual.parent
                            virtual.move(this, home)
                            if (emptied.children.isEmpty()) emptied.delete(this)
                        }
                        for (file in files) {
                            val document = PsiDocumentManager.getInstance(project).getDocument(file)!!
                            if (document.text != texts[file]) document.setText(texts.getValue(file))
                        }
                    }
                    PsiDocumentManager.getInstance(project).commitAllDocuments()
                }
            }
        }
        println("Moves over the library in ${System.currentTimeMillis() - started} ms: $moves done, $refusals refused, broken ${broken.size}")
        reasons.entries.sortedByDescending { it.value }.take(20).forEach { println("  ${it.value} × ${it.key}") }
        broken.take(40).forEach { println("  $it") }
        assertTrue("nothing was moved", moves > 0)
        assertEquals(broken.take(6).joinToString("\n"), 0, broken.size)
    }
}
