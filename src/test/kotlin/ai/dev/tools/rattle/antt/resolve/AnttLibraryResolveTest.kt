package ai.dev.tools.rattle.antt.resolve

import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttImportItem
import ai.dev.tools.rattle.antt.psi.AnttModulePath
import ai.dev.tools.rattle.antt.psi.AnttNameRef
import ai.dev.tools.rattle.antt.psi.AnttUseDecl
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * Resolves the `use` lines of AnTT's own library, from a checkout of its repository. They are the ground
 * truth of how modules are named: the checker accepts every one of them.
 */
class AnttLibraryResolveTest : BasePlatformTestCase() {
    private val library: File? = Corpus.root?.resolve("antt/lib")?.takeIf { it.isDirectory }

    private fun addLibrary(): List<PsiFile> {
        val library = library ?: return emptyList()
        val added = ArrayList<PsiFile>()
        library.walkTopDown().filter { it.isFile && (it.extension == "antt" || it.name == "antt-project.json") }
            .sortedBy { it.path }.forEach {
                val file = myFixture.addFileToProject("lib/${it.relativeTo(library).path}", it.readText())
                if (file is AnttFile) added += file
            }
        return added
    }

    private fun resolves(ref: AnttNameRef): Boolean =
        (ref.reference as PsiPolyVariantReference).multiResolve(false).isNotEmpty()

    fun `test the library's use lines resolve`() {
        if (library == null) {
            println("no corpus")
            return
        }
        val files = addLibrary()
        assertTrue(files.size > 100)
        var paths = 0
        var items = 0
        val lostPaths = ArrayList<String>()
        val lostItems = ArrayList<String>()
        val started = System.currentTimeMillis()
        for (file in files) {
            for (decl in PsiTreeUtil.findChildrenOfType(file, AnttUseDecl::class.java)) {
                val path = decl.path ?: continue
                val segments = path.segments
                // The prelude is no text: its modules are built into the checker.
                if (segments.firstOrNull()?.text == "Prim") continue
                val where = file.virtualFile.path.removePrefix("/src/")
                for (segment in segments) {
                    paths++
                    if (!resolves(segment)) lostPaths += "$where: ${path.text} at ${segment.text}"
                }
                for (item in decl.items) {
                    val name = item.nameRef ?: continue
                    if (item.isGlob) continue
                    items++
                    if (!resolves(name)) lostItems += "$where: from ${path.text} use ${name.text}"
                }
            }
        }
        val spent = System.currentTimeMillis() - started
        println("AnTT library: ${files.size} files, $paths names of paths (${lostPaths.size} lost), $items items (${lostItems.size} lost), $spent ms")
        lostPaths.take(15).forEach { println("  path  $it") }
        lostItems.take(25).forEach { println("  item  $it") }
        assertEquals("paths lost of $paths: ${lostPaths.take(5)}", 0, lostPaths.size)
        assertEquals("items lost of $items: ${lostItems.take(5)}", 0, lostItems.size)
    }

    fun `test names of terms mostly resolve`() {
        if (library == null) {
            println("no corpus")
            return
        }
        val files = addLibrary()
        var all = 0
        var found = 0
        val lost = HashMap<String, Int>()
        val started = System.currentTimeMillis()
        for (file in files.filter { it.virtualFile.path.contains("/lib/src/List") || it.virtualFile.path.contains("/lib/src/Bool") }) {
            for (ref in PsiTreeUtil.findChildrenOfType(file, AnttNameRef::class.java)) {
                if (ref.parent is AnttModulePath || ref.parent is AnttImportItem) continue
                all++
                if (resolves(ref)) found++ else lost.merge(ref.text, 1, Int::plus)
            }
        }
        val spent = System.currentTimeMillis() - started
        println("AnTT terms: resolved $found of $all names (${found * 100 / maxOf(all, 1)}%) in $spent ms")
        println("  lost most: " + lost.entries.sortedByDescending { it.value }.take(40).joinToString(" ") { "${it.key}×${it.value}" })
        assertTrue(all > 1000)
        assertTrue("resolved $found of $all", found * 100 >= all * 90)
    }
}
