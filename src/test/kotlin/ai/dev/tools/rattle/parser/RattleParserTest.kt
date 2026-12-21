package ai.dev.tools.rattle.parser

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.ParsingTestCase

/** Each `.rt` file of `testData/parser` has its tree beside it, in a `.txt` file. */
class RattleParserTest : ParsingTestCase("parser", "rt", RattleParserDefinition()) {
    override fun getTestDataPath(): String = "src/test/testData"

    override fun skipSpaces(): Boolean = true

    override fun includeRanges(): Boolean = false

    private fun doValidTest() {
        doTest(true)
        assertNull("a syntax error", PsiTreeUtil.findChildOfType(myFile, PsiErrorElement::class.java)?.let {
            "${it.errorDescription} at ${it.textOffset}"
        })
    }

    fun testContracts() = doValidTest()

    fun testItems() = doValidTest()

    fun testExpressions() = doValidTest()

    fun testTypes() = doValidTest()

    fun testRecovery() {
        doTest(true)
        assertNotNull(PsiTreeUtil.findChildOfType(myFile, PsiErrorElement::class.java))
    }
}
