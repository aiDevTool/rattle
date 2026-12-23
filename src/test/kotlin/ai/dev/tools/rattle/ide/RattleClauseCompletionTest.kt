package ai.dev.tools.rattle.ide

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** What is offered in the AnTT text of a clause. */
class RattleClauseCompletionTest : BasePlatformTestCase() {
    private var autocomplete = true

    override fun setUp() {
        super.setUp()
        autocomplete = CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION
        CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION = false
    }

    override fun tearDown() {
        try {
            CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION = autocomplete
        } finally {
            super.tearDown()
        }
    }

    private val specs = """
        pub mod linux
        abbrev pub below : ℕ → ℕ
        abbrev pub is_odd : ℕ → Type 0
        pub data Mode : Type 0 where
          shut : Mode
    """.trimIndent()

    /** The variants at the caret of the root of a crate `sift`, which has specs and a library `native` beside it. */
    private fun variants(root: String, withSpecs: Boolean = true): List<String> {
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        if (withSpecs) {
            myFixture.addFileToProject("sift/specs/Lib.antt", specs)
            myFixture.addFileToProject("sift/specs/linux.antt", "pub request : ℕ → Type 0\npub reply : ℕ")
        }
        myFixture.addFileToProject("native/antt-project.json", "{\"name\": \"native\"}")
        myFixture.addFileToProject("native/src/Lib.antt", "pub mod List")
        myFixture.addFileToProject("native/src/List.antt", "pub get_elem? : ℕ → ℕ\npub item : ℕ")
        val file = myFixture.addFileToProject("sift/src/lib.rt", root.trimIndent())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        return myFixture.completeBasic().orEmpty().map { it.lookupString }
    }

    private fun has(root: String, vararg names: String) {
        val found = variants(root)
        for (name in names) assertTrue("'$name' is missing among $found", name in found)
    }

    private fun hasNot(root: String, vararg names: String) {
        val found = variants(root)
        for (name in names) assertFalse("'$name' should not be among $found", name in found)
    }

    // Bare names

    fun `test the parameters of the function`() = has(
        """
        pub fn find(needle: u32, limit: u32) -> u32
            ensures { <caret> }
        { needle }
        """,
        "needle", "limit", "result", "specs", "types",
    )

    fun `test a requires clause has no result`() = hasNot(
        """
        pub fn find(needle: u32) -> u32
            requires { <caret> }
        { needle }
        """,
        "result",
    )

    fun `test a function that returns nothing has no result`() = hasNot(
        """
        pub fn find(needle: u32)
            ensures { <caret> }
        {}
        """,
        "result",
    )

    fun `test a method has self`() = has(
        """
        struct Stack { len: usize }
        impl Stack {
            pub fn len(&self) -> usize
                ensures { <caret> }
            { self.len }
        }
        """,
        "self", "result",
    )

    fun `test a free function has no self`() = hasNot(
        """
        pub fn find(needle: u32) -> u32
            ensures { <caret> }
        { needle }
        """,
        "self",
    )

    fun `test a parameter of another function is not offered`() = hasNot(
        """
        pub fn other(elsewhere: u32) {}
        pub fn find(needle: u32) -> u32
            ensures { <caret> }
        { needle }
        """,
        "elsewhere",
    )

    fun `test a ghost parameter of the function`() = has(
        """
        pub fn find(needle: u32) -> u32
            ghost seen: { ℕ }
            ensures { <caret> }
        { needle }
        """,
        "seen",
    )

    fun `test the fields in an invariant`() {
        val found = variants(
            """
            pub struct Stack {
                slots: u32,
                len: usize,
                ghost packed: { <caret> },
            }
            """,
        )
        assertTrue(found.toString(), "slots" in found && "len" in found && "specs" in found)
        assertFalse(found.toString(), "result" in found)
        assertFalse(found.toString(), "packed" in found)
    }

    fun `test a name by the letters that begin it`() {
        val found = variants(
            """
            pub fn find(needle: u32, next: u32, limit: u32) -> u32
                ensures { result ≡ ne<caret> }
            { needle }
            """,
        )
        assertEquals(listOf("needle", "next"), found.sorted())
    }

    fun `test a crate without specs offers none`() {
        val found = variants("pub fn find(needle: u32)\n    requires { <caret> }\n{}", withSpecs = false)
        assertFalse(found.toString(), "specs" in found)
        assertTrue(found.toString(), "types" in found && "needle" in found)
    }

    // What the ghost lines bring

    fun `test a name that a ghost line brings`() = has(
        """
        ghost { from native.List use get_elem? as item_at, item };
        pub fn find(needle: u32)
            requires { <caret> }
        {}
        """,
        "item_at", "item",
    )

    fun `test the old name of a renamed ghost item is not offered`() = hasNot(
        """
        ghost { from native.List use get_elem? as item_at };
        pub fn find(needle: u32)
            requires { <caret> }
        {}
        """,
        "get_elem?",
    )

    // specs.

    fun `test the names of the specs`() {
        val found = variants("pub fn find(needle: u32)\n    requires { specs.<caret> }\n{}")
        assertTrue(found.toString(), found.containsAll(listOf("below", "is_odd", "Mode", "shut", "linux")))
        assertFalse(found.toString(), "needle" in found)
        assertFalse(found.toString(), "types" in found)
    }

    fun `test the names of the specs by the letters that begin them`() {
        val found = variants("pub fn find(needle: u32)\n    requires { 0 < specs.be<caret> needle }\n{}")
        assertEquals(listOf("below"), found)
    }

    fun `test the names of a module of the specs`() {
        val found = variants("pub fn find(needle: u32)\n    requires { specs.linux.<caret> }\n{}")
        assertEquals(listOf("reply", "request"), found.sorted())
    }

    fun `test the constructors of a type of the specs`() {
        val found = variants("pub fn find(needle: u32)\n    requires { specs.Mode.<caret> }\n{}")
        assertEquals(listOf("shut"), found)
    }

    fun `test nothing after an unknown module of the specs`() {
        assertEmpty(variants("pub fn find(needle: u32)\n    requires { specs.nowhere.<caret> }\n{}"))
    }

    fun `test the specs in a file of a module`() {
        myFixture.addFileToProject("sift/src/deep.rt", "pub fn small(limit: u32)\n    ensures { specs.<caret> }\n{}")
        variants("mod deep;")
        myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir("sift/src/deep.rt"))
        val found = myFixture.completeBasic().orEmpty().map { it.lookupString }
        assertTrue(found.toString(), "below" in found)
    }

    // types.

    fun `test the types of the crate`() {
        val found = variants(
            """
            pub struct Held;
            pub enum Flow { Continue, Break }
            pub const LIMIT: u32 = 9;
            pub mod fmt { pub struct Arguments; }
            pub fn find(needle: u32)
                requires { types.<caret> }
            {}
            """,
        )
        assertTrue(found.toString(), found.containsAll(listOf("Held", "Flow", "LIMIT", "fmt")))
        assertFalse(found.toString(), "find" in found)
        assertFalse(found.toString(), "needle" in found)
    }

    fun `test the types of a module of the crate`() {
        val found = variants(
            """
            pub mod fmt { pub struct Arguments; pub fn write() {} }
            pub fn find(needle: u32)
                requires { types.fmt.<caret> }
            {}
            """,
        )
        assertEquals(listOf("Arguments"), found)
    }

    // What is written

    fun `test choosing specs writes its dot`() {
        val found = variants("pub fn find(needle: u32)\n    requires { spe<caret> }\n{}")
        assertEquals(listOf("specs"), found)
        myFixture.lookup.currentItem = myFixture.lookupElements!!.first()
        myFixture.finishLookup('\n')
        myFixture.checkResult("pub fn find(needle: u32)\n    requires { specs.<caret> }\n{}")
    }

    fun `test choosing a name of the specs writes it`() {
        variants("pub fn find(needle: u32)\n    requires { specs.is<caret> needle }\n{}")
        myFixture.lookup.currentItem = myFixture.lookupElements!!.first { it.lookupString == "is_odd" }
        myFixture.finishLookup('\n')
        myFixture.checkResult("pub fn find(needle: u32)\n    requires { specs.is_odd<caret> needle }\n{}")
    }

    fun `test the body of a function is not a clause`() = hasNot(
        """
        pub fn find(needle: u32) -> u32 { <caret> }
        """,
        "specs", "types", "result",
    )

    // What a clause sees

    private fun typeTexts(root: String): Map<String, String?> {
        variants(root)
        return myFixture.lookupElements.orEmpty().associate { element ->
            val shown = com.intellij.codeInsight.lookup.LookupElementPresentation()
            element.renderElement(shown)
            element.lookupString to shown.typeText
        }
    }

    fun `test a parameter is shown as the clause sees it`() {
        val shown = typeTexts(
            """
            pub struct Vec<T> { first: T }
            pub fn push(count: u8, shift: i32, items: &mut Vec<u8>, all: &[u16], other: *const u8)
                requires { <caret> }
            {}
            """,
        )
        assertEquals("count : ℕ", shown["count"])
        assertEquals("shift : ℤ", shown["shift"])
        assertEquals("items.old, items.new : List ℕ", shown["items"])
        assertEquals("all.now : List ℕ", shown["all"])
        assertEquals("parameter", shown["other"])
    }

    private val tally = """
        pub struct Tally { received: u32, name: char }
        pub fn add(tally: &mut Tally, seen: &Tally, plain: Tally)
            ensures { %s }
        {}
    """

    fun `test the words after a mutable reference`() =
        assertEquals(listOf("new", "old"), variants(tally.format("tally.<caret>"), withSpecs = false).sorted())

    fun `test the word after a shared reference`() = assertEquals(listOf("now"), variants(tally.format("seen.<caret>"), withSpecs = false))

    fun `test the fields of a value`() =
        assertEquals(listOf("name", "received"), variants(tally.format("plain.<caret>"), withSpecs = false).sorted())

    fun `test the fields of what a reference points to`() =
        assertEquals(listOf("name", "received"), variants(tally.format("tally.old.<caret>"), withSpecs = false).sorted())
}
