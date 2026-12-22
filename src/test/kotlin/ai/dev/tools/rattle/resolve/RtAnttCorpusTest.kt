package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttUseDecl
import ai.dev.tools.rattle.antt.resolve.AnttScope
import ai.dev.tools.rattle.psi.RtAnttBlock
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * Resolves the names between Rattle and AnTT in two crates of Rattle's own library, from a checkout of its
 * repository: `specs.x` in the clauses, and the paths `Rattle.c.specs` and `Rattle.c.crate.proofs` in the
 * crates' AnTT.
 */
class RtAnttCorpusTest : BasePlatformTestCase() {
    private val crates = listOf("alloc", "heap")

    private val library: File? = Corpus.root?.resolve("rattle/library")?.takeIf { it.isDirectory }

    private fun addCrates(): List<PsiFile> {
        val library = library ?: return emptyList()
        val added = ArrayList<PsiFile>()
        for (crate in crates) {
            val folder = library.resolve(crate)
            myFixture.addFileToProject("library/$crate/BUILD.bazel", folder.resolve("BUILD.bazel").readText())
            for (area in listOf("src", "specs", "proofs")) {
                folder.resolve(area).walkTopDown().filter { it.isFile && (it.extension == "rt" || it.extension == "antt") }
                    .sortedBy { it.path }.forEach {
                        added += myFixture.addFileToProject("library/$crate/$area/${it.relativeTo(folder.resolve(area)).path}", it.readText())
                    }
            }
        }
        return added
    }

    /**
     * Whether a module has a name at all. What it passes on from `core` or from the logic's libraries leads
     * nowhere here, since those are not copied.
     */
    private fun known(module: PsiElement?, name: String): Boolean = module is AnttFile && name in AnttScope.table(module).entries

    /** The names that the build writes: how many of those after `needs.`, `goals.` and `types.` lead to the crate's Rattle. */
    fun `test the generated names lead to the crate's Rattle`() {
        if (library == null) {
            println("no corpus")
            return
        }
        val files = addCrates()
        val all = HashMap<String, Int>()
        val lost = HashMap<String, HashMap<String, Int>>()
        for (file in files.filterIsInstance<AnttFile>()) {
            for (ref in PsiTreeUtil.findChildrenOfType(file, ai.dev.tools.rattle.antt.psi.AnttNameRef::class.java)) {
                val qualifier = ref.qualifier ?: continue
                val module = (qualifier.reference as PsiPolyVariantReference).multiResolve(false).firstOrNull()?.element as? RtFile ?: continue
                check(module.name == "lib.rt")
                val kind = qualifier.referenceName
                all.merge(kind, 1, Int::plus)
                if ((ref.reference as PsiPolyVariantReference).multiResolve(false).isEmpty()) {
                    lost.getOrPut(kind) { HashMap() }.merge(ref.referenceName, 1, Int::plus)
                }
            }
        }
        val total = all.values.sum()
        val lostTotal = lost.values.sumOf { it.values.sum() }
        println("Generated: $total names after a generated module, $lostTotal lost")
        for ((kind, count) in all.entries.sortedByDescending { it.value }) {
            val missing = lost[kind].orEmpty()
            println("  $kind: $count, lost ${missing.values.sum()}: " + missing.entries.sortedByDescending { it.value }.take(12).joinToString(" ") { "${it.key}×${it.value}" })
        }
        assertTrue(total > 500)
        assertTrue("lost $lostTotal of $total", lostTotal * 100 <= total)
    }

    /** How many functions of the crates have a definition of the proofs that answers for them, and how long it takes to find. */
    fun `test the functions' proofs are found`() {
        if (library == null) {
            println("no corpus")
            return
        }
        val files = addCrates()
        val started = System.currentTimeMillis()
        var functions = 0
        var proved = 0
        var proofs = 0
        for (file in files.filterIsInstance<RtFile>()) {
            for (function in PsiTreeUtil.findChildrenOfType(file, ai.dev.tools.rattle.psi.RtFunction::class.java)) {
                functions++
                val found = RtProofs.of(function)
                if (found.isNotEmpty()) proved++
                proofs += found.size
                for (proof in found) assertTrue(RtProofs.functions(proof).any { it === function })
            }
        }
        println("Proofs: $functions functions, $proved with proofs, $proofs proofs, ${System.currentTimeMillis() - started} ms")
        assertTrue(proved > 50)
    }

    /** How many of the fields `loop-NAME` of the proofs' records lead to a loop of their function. */
    fun `test the invariants lead to their loops`() {
        if (library == null) {
            println("no corpus")
            return
        }
        val files = addCrates()
        var fields = 0
        val lost = ArrayList<String>()
        for (file in files.filterIsInstance<AnttFile>()) {
            for (ref in PsiTreeUtil.findChildrenOfType(file, ai.dev.tools.rattle.antt.psi.AnttNameRef::class.java)) {
                if (!ref.referenceName.startsWith("loop-") || ref.qualifier != null) continue
                if (PsiTreeUtil.nextVisibleLeaf(ref)?.text != "=") continue
                fields++
                if (RtProofs.loopTargets(ref).isEmpty()) lost += "${file.name}:${ref.referenceName}"
            }
        }
        println("Loops: $fields fields, ${lost.size} lost: ${lost.take(30)}")
        assertTrue(fields > 20)
        assertTrue("lost ${lost.size} of $fields", lost.size * 100 <= fields * 5)
    }

    /** How many of the names that an invariant reads off `now` lead to a variable of its function. */
    fun `test the state of a loop leads to the variables`() {
        if (library == null) {
            println("no corpus")
            return
        }
        val files = addCrates()
        var names = 0
        val lost = HashMap<String, Int>()
        val started = System.currentTimeMillis()
        for (file in files.filterIsInstance<AnttFile>()) {
            for (ref in PsiTreeUtil.findChildrenOfType(file, ai.dev.tools.rattle.antt.psi.AnttNameRef::class.java)) {
                val head = ref.qualifier ?: continue
                if (head.qualifier != null || head.referenceName != "now" || ref.referenceName == "args") continue
                if (RtProofState.targets(head).isNotEmpty()) continue
                names++
                if (RtProofState.targets(ref).isEmpty()) lost.merge("${file.name}:${ref.referenceName}", 1, Int::plus)
            }
        }
        val missed = lost.values.sum()
        println("State: $names names after `now`, $missed lost in ${System.currentTimeMillis() - started} ms: ${lost.entries.sortedByDescending { it.value }.take(40)}")
        assertTrue(names > 20)
        assertTrue("lost $missed of $names", missed * 100 <= names * 8)
    }

    fun `test the names between a crate's Rattle and its AnTT resolve`() {
        if (library == null) {
            println("no corpus")
            return
        }
        val files = addCrates()
        var chains = 0
        val lostChains = HashMap<String, Int>()
        for (file in files.filterIsInstance<RtFile>()) {
            for (block in PsiTreeUtil.findChildrenOfType(file, RtAnttBlock::class.java)) {
                for (reference in block.references.filterIsInstance<RtClauseChainReference>()) {
                    val text = reference.rangeInElement.substring(block.text)
                    val chain = block.text.substring(0, reference.rangeInElement.endOffset).takeLastWhile { !it.isWhitespace() && it != '(' }
                    // The first name after `specs` is one of the crate's own table.
                    if (!chain.startsWith("specs.") || chain.count { it == '.' } != 1) continue
                    chains++
                    if (reference.multiResolve(false).isEmpty() && !known(RtAnttBridge.specs(block), text)) {
                        lostChains.merge(chain, 1, Int::plus)
                    }
                }
            }
        }
        var paths = 0
        var items = 0
        val lostPaths = HashMap<String, Int>()
        val lostItems = ArrayList<String>()
        for (file in files.filterIsInstance<AnttFile>()) {
            for (decl in PsiTreeUtil.findChildrenOfType(file, AnttUseDecl::class.java)) {
                val path = decl.path ?: continue
                val text = path.text
                val own = crates.any { text.startsWith("Rattle.$it.specs") || text.startsWith("Rattle.$it.crate.proofs") }
                if (!own) continue
                for (segment in path.segments) {
                    paths++
                    if ((segment.reference as PsiPolyVariantReference).multiResolve(false).isEmpty()) lostPaths.merge(text, 1, Int::plus)
                }
                for (item in decl.items) {
                    val name = item.nameRef ?: continue
                    if (item.isGlob) continue
                    items++
                    if ((name.reference as PsiPolyVariantReference).multiResolve(false).isNotEmpty()) continue
                    val module = (path.segments.last().reference as PsiPolyVariantReference).multiResolve(false).firstOrNull()?.element
                    if (!known(module, name.referenceName)) lostItems += "$text: ${name.text}"
                }
            }
        }
        println("Bridge: ${files.size} files; specs.x in clauses $chains (${lostChains.values.sum()} lost); paths $paths (${lostPaths.values.sum()} lost); items $items (${lostItems.size} lost)")
        println("  chains lost: " + lostChains.entries.sortedByDescending { it.value }.take(15).joinToString(" ") { "${it.key}×${it.value}" })
        println("  paths lost: " + lostPaths.entries.sortedByDescending { it.value }.take(10).joinToString(" ") { "${it.key}×${it.value}" })
        println("  items lost: " + lostItems.take(15).joinToString(" | "))
        assertTrue(chains > 100)
        assertTrue(paths > 100)
        assertTrue("specs.x lost ${lostChains.values.sum()} of $chains", lostChains.values.sum() * 100 <= chains)
        assertTrue("paths lost ${lostPaths.values.sum()} of $paths", lostPaths.values.sum() == 0)
        assertTrue("items lost ${lostItems.size} of $items", lostItems.size * 100 <= items)
    }
}
