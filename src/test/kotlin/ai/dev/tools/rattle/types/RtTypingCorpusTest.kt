package ai.dev.tools.rattle.types

import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * The types that the plugin finds in code that uses Rattle's own library, from a checkout of its
 * repository: a program's variables, and how much of the library's own code it can type.
 */
class RtTypingCorpusTest : BasePlatformTestCase() {
    private val crates = listOf("core", "alloc", "std", "heap", "os", "access", "global")

    private val library: File? = Corpus.root?.resolve("rattle/library")?.takeIf { it.isDirectory }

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

    private fun types(file: PsiFile): Map<String, String> =
        PsiTreeUtil.collectElementsOfType(file, RtBindingPat::class.java).filter { it.isDeclaration }
            .associate { (it.name ?: "") to RtTyping.typeOfBinding(it).render() }

    fun `test a program's variables have the library's types`() {
        if (library == null) return println("no corpus")
        addLibrary()
        myFixture.addFileToProject("app/BUILD.bazel", "rattle_binary(\n    name = \"app\",\n    deps = [\"//library/std\"],\n)\n")
        val file = myFixture.addFileToProject(
            "app/src/main.rt",
            """
            fn main() {
                let mut words: Vec<String> = Vec::new();
                let first = words.pop();
                let size = words.len();
                let text = String::new();
                let length = text.len();
                let maybe = Some(3u8);
                let doubled = maybe.map(|n| n as u32 * 2);
                let inner = maybe.unwrap();
                let slice = words.as_slice();
                let head = slice.first();
                let made = vec![1u8, 2];
                let boxed = Box::new(5u16);
                let range = 0..size;
                for word in &words { let each = word; }
                for index in 0..size { let position = index; }
                for letter in text.chars() { let one = letter; }
                let bytes = text.as_bytes();
                let byte = bytes[0];
                let answer: Result<u8, String> = Ok(1);
                if let Ok(good) = answer {}
                let fallen = answer.is_err();
                let total = made.iter().map(|b| *b as u64).count();
            }
            """.trimIndent(),
        )
        val found = types(file)
        println(found.entries.joinToString("\n") { "  ${it.key}: ${it.value}" })
        val expected = mapOf(
            "first" to "Option<String>",
            "size" to "usize",
            "text" to "String",
            "length" to "usize",
            "maybe" to "Option<u8>",
            "doubled" to "Option<u32>",
            "inner" to "u8",
            "slice" to "&[String]",
            "head" to "Option<&String>",
            "boxed" to "Box<u16>",
            "words" to "Vec<String>",
            "made" to "Vec<u8>",
            "range" to "Range<usize>",
            "each" to "&String",
            "position" to "usize",
            "one" to "char",
            "bytes" to "&[u8]",
            "byte" to "u8",
            "good" to "u8",
            "fallen" to "bool",
            "total" to "usize",
        )
        val wrong = expected.filter { found[it.key] != it.value }.map { "${it.key}: ${found[it.key]} and not ${it.value}" }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    fun `test most of the library's own code has types`() {
        if (library == null) return println("no corpus")
        val files = addLibrary()
        var variables = 0
        var typed = 0
        var calls = 0
        var resolved = 0
        var fields = 0
        var found = 0
        val lost = HashMap<String, Int>()
        val started = System.currentTimeMillis()
        for (file in files.filterIndexed { index, _ -> index % 7 == 0 }) {
            for (binding in PsiTreeUtil.collectElementsOfType(file, RtBindingPat::class.java)) {
                if (!binding.isDeclaration) continue
                variables++
                if (RtTyping.typeOfBinding(binding).isKnown) typed++
            }
            for (element in PsiTreeUtil.collectElements(file) { it.node.elementType === RtElementTypes.METHOD_CALL_EXPR }) {
                calls++
                if (element.references.any { it.resolve() != null || (it as? com.intellij.psi.PsiPolyVariantReference)?.multiResolve(false)?.isNotEmpty() == true }) {
                    resolved++
                } else {
                    val name = element.node.findChildByType(ai.dev.tools.rattle.lexer.RtTokens.IDENTIFIER)?.text ?: "?"
                    val receiver = RtTyping.typeOf(element.firstChild).render()
                    lost.merge("$receiver.$name", 1, Int::plus)
                }
            }
            for (element in PsiTreeUtil.collectElements(file) { it.node.elementType === RtElementTypes.FIELD_EXPR }) {
                fields++
                if (RtTyping.fieldOf(element) != null) found++
            }
        }
        fun share(part: Int, whole: Int) = if (whole == 0) 0 else part * 100 / whole
        println("variables with a type: $typed of $variables (${share(typed, variables)}%)")
        println("method calls resolved: $resolved of $calls (${share(resolved, calls)}%)")
        println("fields resolved: $found of $fields (${share(found, fields)}%)")
        println("in ${System.currentTimeMillis() - started} ms")
        println("methods most often lost: " + lost.entries.sortedByDescending { it.value }.take(60).joinToString { "${it.key}×${it.value}" })
        assertTrue("variables: ${share(typed, variables)}%", share(typed, variables) >= VARIABLES)
        assertTrue("method calls: ${share(resolved, calls)}%", share(resolved, calls) >= CALLS)
        assertTrue("fields: ${share(found, fields)}%", share(found, fields) >= FIELDS)
    }

    private companion object {
        /** The least shares, in percent, of the library's variables, method calls and fields that have to be typed. */
        const val VARIABLES = 93
        const val CALLS = 93
        const val FIELDS = 97
    }
}
