package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtUseTree
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * Resolves names against Rattle's own library, from a checkout of its repository. A program's `Some`,
 * `Vec` and `println!` have to lead into `core` and `std` as they are written there.
 */
class RtLibraryResolveTest : BasePlatformTestCase() {
    private val crates = listOf("core", "alloc", "std", "heap", "os", "access", "global")

    private val library: File? = Corpus.root?.resolve("rattle/library")?.takeIf { it.isDirectory }

    /** Copies the library's crates into the project, and says which files of them it has. */
    private fun addLibrary(): List<PsiFile> {
        val library = library ?: return emptyList()
        val added = ArrayList<PsiFile>()
        for (crate in crates) {
            val folder = library.resolve(crate)
            myFixture.addFileToProject("library/$crate/BUILD.bazel", folder.resolve("BUILD.bazel").readText())
            folder.resolve("src").walkTopDown().filter { it.isFile && it.extension == "rt" }.sortedBy { it.path }.forEach {
                added += myFixture.addFileToProject("library/$crate/src/${it.relativeTo(folder.resolve("src")).path}", it.readText())
            }
        }
        return added
    }

    private fun target(file: PsiFile, text: String, occurrence: Int = 0): String {
        var offset = -1
        repeat(occurrence + 1) { offset = file.text.indexOf(text, offset + 1) }
        check(offset >= 0) { "no '$text'" }
        val reference = file.findReferenceAt(offset) ?: return "no reference"
        val targets = (reference as? PsiPolyVariantReference)?.multiResolve(false)?.mapNotNull { it.element }
            ?: listOfNotNull(reference.resolve())
        return targets.joinToString(", ") { describe(it) }.ifEmpty { "unresolved" }
    }

    private fun describe(element: PsiElement): String {
        val path = element.containingFile.virtualFile.path.removePrefix("/src/library/")
        return if (element is PsiFile) path else "$path ${(element as? PsiNamedElement)?.name}"
    }

    fun `test a program's names lead into the library`() {
        if (library == null) {
            println("no corpus")
            return
        }
        addLibrary()
        myFixture.addFileToProject("app/BUILD.bazel", "rattle_binary(\n    name = \"app\",\n    deps = [\"//library/std\"],\n)\n")
        val file = myFixture.addFileToProject(
            "app/src/main.rt",
            """
            use std::sync::atomic::{AtomicUsize, Ordering};
            use std::thread;

            fn longest(words: Vec<String>, limit: Option<usize>) -> Result<usize, String> {
                let mut best = String::new();
                let count = AtomicUsize::new(0);
                for word in words {
                    if word.len() > best.len() { best = word.clone(); }
                }
                println!("{}", best);
                assert!(best.len() < 100);
                match limit {
                    Some(most) if most < best.len() => Err(best),
                    None => Ok(best.len()),
                    _ => Ok(0),
                }
            }
            """.trimIndent(),
        )
        assertEquals("std/src/lib.rt", target(file, "std::sync"))
        assertEquals("std/src/lib.rt sync", target(file, "sync::atomic"))
        assertEquals("std/src/lib.rt thread", target(file, "thread;"))
        assertEquals("std/src/string.rt String", target(file, "String>"))
        assertEquals("core/src/option.rt Option", target(file, "Option<usize>"))
        assertEquals("core/src/result.rt Result", target(file, "Result<usize"))
        assertEquals("std/src/string.rt String", target(file, "String::new"))
        assertEquals("std/src/string.rt len", target(file, "len()", 1))
        assertEquals("std/src/macros.rt println", target(file, "println"))
        assertEquals("core/src/option.rt Some", target(file, "Some(most)"))
        assertEquals("core/src/option.rt None", target(file, "None =>"))
        assertEquals("core/src/result.rt Err", target(file, "Err(best)"))
        assertEquals("core/src/result.rt Ok", target(file, "Ok(best"))
        assertTrue(target(file, "Vec<String>"), target(file, "Vec<String>").endsWith(" Vec"))
        assertTrue(target(file, "AtomicUsize::new"), target(file, "AtomicUsize::new").endsWith(" AtomicUsize"))
        assertTrue(target(file, "assert!"), target(file, "assert!").endsWith(" assert"))
    }

    fun `test the library's own names resolve`() {
        if (library == null) {
            println("no corpus")
            return
        }
        val files = addLibrary()
        var paths = 0
        var resolved = 0
        val unresolved = HashMap<String, Int>()
        val started = System.currentTimeMillis()
        // Every seventh file is enough to meet each kind of code, and keeps the test short.
        for (file in files.filterIndexed { index, _ -> index % 7 == 0 }) {
            for (element in PsiTreeUtil.collectElements(file) { it is RtPath || it is RtUseTree }) {
                for (reference in element.references) {
                    paths++
                    val found = (reference as PsiPolyVariantReference).multiResolve(false)
                    if (found.isNotEmpty()) resolved++ else unresolved.merge(reference.canonicalText, 1, Int::plus)
                }
            }
        }
        val share = if (paths == 0) 0 else resolved * 100 / paths
        println("resolved $resolved of $paths names ($share%) in ${System.currentTimeMillis() - started} ms")
        println("most often unresolved: " + unresolved.entries.sortedByDescending { it.value }.take(40).joinToString { "${it.key}×${it.value}" })
        // The rest are mostly the built-in types, such as `usize`, which no file declares.
        assertTrue("only $share% of the library's names resolve", share >= 85)
    }
}
