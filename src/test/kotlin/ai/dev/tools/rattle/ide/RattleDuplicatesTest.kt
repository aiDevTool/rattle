package ai.dev.tools.rattle.ide

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jetbrains.clones.DuplicateInspection

/** The inspection "Duplicated code fragment" over Rattle's code. */
class RattleDuplicatesTest : BasePlatformTestCase() {
    private fun body(sum: String, item: String) = """
        let mut $sum = 0;
        let mut index = 0;
        while index < items.len() {
            let $item = items[index];
            if $item > limit {
                $sum = $sum + $item - limit;
            } else {
                $sum = $sum + limit - $item;
            }
            index = index + 1;
        }
        if $sum > limit * 2 {
            $sum = limit * 2;
        }
        $sum
    """

    private fun duplicates(first: String, second: String): List<String> {
        myFixture.enableInspections(DuplicateInspection())
        myFixture.addFileToProject("src/other.rt", second)
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject("src/lib.rt", first).virtualFile)
        return myFixture.doHighlighting().filter { it.description?.contains("Duplicate") == true }.map { it.description }
    }

    fun `test the same code in two files is a duplicate`() {
        val found = duplicates(
            "fn first(items: &[u32], limit: u32) -> u32 {${body("sum", "item")}}\n",
            "fn second(items: &[u32], limit: u32) -> u32 {${body("sum", "item")}}\n",
        )
        assertTrue(found.toString(), found.isNotEmpty())
    }

    fun `test other names of variables are the same code`() {
        val found = duplicates(
            "fn first(items: &[u32], limit: u32) -> u32 {${body("sum", "item")}}\n",
            "// Another.\nfn second(items: &[u32], limit: u32) -> u32 {${body("total", "each")}}\n",
        )
        assertTrue(found.toString(), found.isNotEmpty())
    }

    fun `test other code is no duplicate`() {
        val found = duplicates(
            "fn first(items: &[u32], limit: u32) -> u32 {${body("sum", "item")}}\n",
            "fn second(items: &[u32]) -> usize {\n    let mut count = 0;\n    for item in items {\n        if *item == 0 { count += 1; }\n    }\n    count\n}\n",
        )
        assertTrue(found.toString(), found.isEmpty())
    }
}
