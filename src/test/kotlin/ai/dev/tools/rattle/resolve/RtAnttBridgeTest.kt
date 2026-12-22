package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.antt.resolve.AnttResolveTestBase
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil

/** Names that lead from a crate's Rattle into its AnTT, and back. */
class RtAnttBridgeTest : AnttResolveTestBase() {
    private val build = "sift/BUILD.bazel" to "rattle_library(name = \"sift\")"

    private fun text(path: String): String = FileDocumentManager.getInstance().getDocument(myFixture.findFileInTempDir(path))!!.text

    // specs.NAME

    fun `test a name of the crate's specs`() = check(
        build,
        "sift/src/lib.rt" to "pub fn small(limit: u32) -> u32\n    ensures { result ≡ specs.⟦below limit }\n{ limit }",
        "sift/specs/Lib.antt" to "abbrev pub ⟪below : ℕ → ℕ\nbelow n = n",
    )

    fun `test specs is the crate's own`() = check(
        build,
        "sift/src/lib.rt" to "pub fn small(limit: u32) -> u32\n    ensures { result ≡ ⟦specs.below limit }\n{ limit }",
        "sift/specs/Lib.antt" to "⟪abbrev pub below : ℕ → ℕ",
    )

    fun `test a name of a module of the specs`() = check(
        build,
        "sift/src/lib.rt" to "pub fn write(n: u32)\n    requires { specs.linux.⟦request n }\n{}",
        "sift/specs/Lib.antt" to "pub mod linux",
        "sift/specs/linux.antt" to "pub ⟪request : ℕ → Type 0",
    )

    fun `test a module of the specs`() = check(
        build,
        "sift/src/lib.rt" to "pub fn write(n: u32)\n    requires { specs.⟦linux.request n }\n{}",
        "sift/specs/Lib.antt" to "pub mod linux",
        "sift/specs/linux.antt" to "⟪pub request : ℕ → Type 0",
    )

    fun `test a name of the specs in a file of a module`() = check(
        build,
        "sift/src/lib.rt" to "mod deep;",
        "sift/src/deep.rt" to "pub fn small(limit: u32)\n    ensures { specs.⟦below limit }\n{}",
        "sift/specs/Lib.antt" to "abbrev pub ⟪below : ℕ → Type 0",
    )

    fun `test a name that the specs lack`() = check(
        build,
        "sift/src/lib.rt" to "pub fn small(limit: u32)\n    ensures { specs.⟦above limit }\n{}",
        "sift/specs/Lib.antt" to "abbrev pub below : ℕ → Type 0",
    )

    fun `test another crate's specs are not this one's`() = check(
        build,
        "sift/src/lib.rt" to "pub fn small(limit: u32)\n    ensures { specs.⟦below limit }\n{}",
        "other/BUILD.bazel" to "rattle_library(name = \"other\")",
        "other/src/lib.rt" to "",
        "other/specs/Lib.antt" to "abbrev pub below : ℕ → Type 0",
    )

    fun `test a name of the specs in an invariant`() = check(
        build,
        "sift/src/lib.rt" to "struct Odd {\n    n: u32,\n    ghost odd: { specs.⟦is_odd n },\n}",
        "sift/specs/Lib.antt" to "abbrev pub ⟪is_odd : ℕ → Type 0",
    )

    fun `test a parameter called specs is no module`() = check(
        build,
        "sift/src/lib.rt" to "pub fn small(limit: u32)\n    ensures { (λ specs. ⟦specs) limit }\n{}",
        "sift/specs/Lib.antt" to "abbrev pub below : ℕ → Type 0",
    )

    // types.NAME

    fun `test a type of the crate`() = check(
        build,
        "sift/src/lib.rt" to "pub struct ⟪Held;\npub fn f()\n    ensures { owns types.⟦Held }\n{}",
    )

    fun `test a constant of the crate`() = check(
        build,
        "sift/src/lib.rt" to "pub const ⟪LIMIT: u32 = 9;\npub fn f() -> u32\n    ensures { result ≡ types.⟦LIMIT }\n{ 9 }",
    )

    fun `test a variant of the crate`() = check(
        build,
        "sift/src/lib.rt" to "pub enum Flow { ⟪Continue, Break }\npub fn f() -> Flow\n    ensures { result ≡ types.⟦Continue }\n{ Flow::Continue }",
    )

    fun `test a type's generated name`() = check(
        build,
        "sift/src/lib.rt" to "pub struct ⟪Held;\npub fn f()\n    ensures { concrete_of types.⟦Held-name }\n{}",
    )

    fun `test a module after types`() = check(
        build,
        "sift/src/lib.rt" to "pub mod fmt { pub struct ⟪Arguments; }\npub fn f()\n    ensures { owns types.fmt.⟦Arguments }\n{}",
    )

    fun `test types is the crate's root`() = check(
        build,
        "sift/src/lib.rt" to "⟪pub struct Held;\npub fn f()\n    ensures { owns ⟦types.Held }\n{}",
    )

    fun `test a type that the crate lacks`() = check(
        build,
        "sift/src/lib.rt" to "pub struct Held;\npub fn f()\n    ensures { owns types.⟦Other }\n{}",
    )

    // ghost { from .. use .. }

    fun `test a name that a ghost item brings`() {
        library("antt/lib/native", "native")
        check(
            build,
            "sift/src/lib.rt" to "ghost { from native.List use item };\npub fn find(n: u32)\n    ensures { ⟦item n ≡ n }\n{}",
            "antt/lib/native/src/Lib.antt" to "pub mod List",
            "antt/lib/native/src/List.antt" to "pub ⟪item : ℕ → ℕ",
        )
    }

    fun `test a name that a ghost item brings under a new name`() {
        library("antt/lib/native", "native")
        check(
            build,
            "sift/src/lib.rt" to "ghost { from native.List use get_elem? as item_at };\npub fn find(n: u32)\n    ensures { ⟦item_at n ≡ n }\n{}",
            "antt/lib/native/src/Lib.antt" to "pub mod List",
            "antt/lib/native/src/List.antt" to "pub ⟪get_elem? : ℕ → ℕ",
        )
    }

    fun `test a name of signs that a ghost item brings`() {
        library("antt/lib/native", "native")
        check(
            build,
            "sift/src/lib.rt" to "ghost { from native.List use get_elem? };\npub fn find(n: u32)\n    ensures { ⟦get_elem? n ≡ n }\n{}",
            "antt/lib/native/src/Lib.antt" to "pub mod List",
            "antt/lib/native/src/List.antt" to "pub ⟪get_elem? : ℕ → ℕ",
        )
    }

    fun `test the item on a ghost line`() {
        library("antt/lib/native", "native")
        check(
            build,
            "sift/src/lib.rt" to "ghost { from native.List use ⟦get_elem? as item_at, ⟦get_elem? };",
            "antt/lib/native/src/Lib.antt" to "pub mod List",
            "antt/lib/native/src/List.antt" to "pub ⟪get_elem? : ℕ → ℕ",
        )
    }

    fun `test the module on a ghost line`() {
        library("antt/lib/native", "native")
        check(
            build,
            "sift/src/lib.rt" to "ghost { from native.⟦List use item };",
            "antt/lib/native/src/Lib.antt" to "pub mod List",
            "antt/lib/native/src/List.antt" to "⟪pub item : ℕ → ℕ",
        )
    }

    fun `test the library on a ghost line`() {
        library("antt/lib/native", "native")
        check(
            build,
            "sift/src/lib.rt" to "ghost { from ⟦native.List use item };",
            "antt/lib/native/src/Lib.antt" to "⟪pub mod List",
            "antt/lib/native/src/List.antt" to "pub item : ℕ → ℕ",
        )
    }

    fun `test a ghost line of another crate's specs`() = check(
        build,
        "sift/src/lib.rt" to "ghost { from Rattle.std.specs.Nodes use ⟦shape_of };",
        "std/BUILD.bazel" to "rattle_library(name = \"std\")",
        "std/src/lib.rt" to "",
        "std/specs/Lib.antt" to "pub mod Nodes",
        "std/specs/Nodes.antt" to "pub ⟪shape_of : ℕ",
    )

    fun `test a parameter hides a ghost item's name`() {
        library("antt/lib/native", "native")
        check(
            build,
            "sift/src/lib.rt" to "ghost { from native.List use item };\npub fn find(⟪item: u32)\n    ensures { ⟦item ≡ 0 }\n{}",
            "antt/lib/native/src/Lib.antt" to "pub mod List",
            "antt/lib/native/src/List.antt" to "pub item : ℕ → ℕ",
        )
    }

    fun `test a name that no ghost item brings`() = check(
        build,
        "sift/src/lib.rt" to "ghost { from native.List use item };\npub fn find(n: u32)\n    ensures { ⟦other n }\n{}",
    )

    fun `test the imports of a ghost item's text`() {
        fun describe(text: String) = RtClauseReferences.ghostImports(text).joinToString("; ") { import ->
            import.path.joinToString(".") { it.name } + ": " + import.item.joinToString(".") { it.name } + import.alias?.let { " as ${it.name}" }.orEmpty()
        }
        assertEquals("native.List: get_elem? as item_at", describe(" from native.List use get_elem? as item_at "))
        assertEquals("a.b: Each; a.b: real", describe("from a.b use Each, real"))
        assertEquals("a.b: c; a.b: d", describe("from a.b {𝓁} use c, d,"))
        assertEquals("M: Pos.val", describe("from M use Pos.val"))
        assertEquals("", describe("from a.b use *"))
        assertEquals("", describe("from a.b use"))
        assertEquals("", describe("x ≡ y"))
        assertEquals("", describe(""))
    }

    // From AnTT into the crates

    fun `test another crate's specs from a proof`() = check(
        build,
        "sift/src/lib.rt" to "",
        "sift/specs/Lib.antt" to "abbrev pub ⟪below : ℕ → ℕ",
        "sift/proofs/Lib.antt" to "pub mod Invariants",
        "sift/proofs/Invariants.antt" to "from Rattle.sift.specs use ⟦below\nlemma : ℕ\nlemma = ⟦below zero",
    )

    fun `test the specs of a crate by its name`() = check(
        build,
        "sift/src/lib.rt" to "",
        "sift/specs/Lib.antt" to "⟪abbrev pub below : ℕ → ℕ",
        "sift/proofs/Invariants.antt" to "from ⟦Rattle.⟦sift.⟦specs use below",
    )

    fun `test a module of a crate's specs`() = check(
        build,
        "sift/src/lib.rt" to "",
        "sift/specs/Lib.antt" to "pub mod Lemmas",
        "sift/specs/Lemmas.antt" to "pub mod Auto",
        "sift/specs/Lemmas/Auto.antt" to "pub ⟪auto : ℕ",
        "sift/proofs/Invariants.antt" to "from Rattle.sift.specs.Lemmas.Auto use ⟦auto",
    )

    fun `test a crate's proofs`() = check(
        build,
        "sift/src/lib.rt" to "",
        "sift/proofs/Lib.antt" to "pub mod Laws\npub mod Bodies",
        "sift/proofs/Laws.antt" to "pub ⟪basic : ℕ",
        "sift/proofs/Bodies.antt" to "from Rattle.sift.crate.proofs.Laws use ⟦basic",
    )

    fun `test what a function is given`() = check(
        build,
        "sift/src/lib.rt" to "pub fn ⟪small(limit: u32) {}\npub fn find() {}",
        "sift/proofs/Lib.antt" to "from Rattle.sift.crate.given use find-given, ⟦small-given\nabbrev pub small : ⟦small-given",
    )

    fun `test what a function needs`() = check(
        build,
        "sift/src/lib.rt" to "mod deep;",
        "sift/src/deep.rt" to "pub fn ⟪max(x: u32) {}",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\npub max : needs.⟦max-needs",
    )

    fun `test a generated module is the crate`() = check(
        build,
        "sift/src/lib.rt" to "⟪pub fn small(limit: u32) {}",
        "sift/proofs/Lib.antt" to "from Rattle.sift.crate.⟦given use small-given",
    )

    fun `test a generated name of no function`() = check(
        build,
        "sift/src/lib.rt" to "pub fn small(limit: u32) {}",
        "sift/proofs/Lib.antt" to "from Rattle.sift.crate.given use ⟦large-given, ⟦given-small",
    )

    // The names that the build writes

    fun `test a goal of a function`() = check(
        build,
        "sift/src/lib.rt" to "pub fn ⟪find(x: u32) {}",
        "sift/proofs/Lib.antt" to "from Rattle.sift.crate.needs use ⟦find-returns-clause-miss-goal",
    )

    fun `test a goal of a function in a module`() = check(
        build,
        "sift/src/lib.rt" to "pub mod vec { pub mod gap { pub fn ⟪drop_run() {} } }\npub fn drop_run() {}",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\nx : needs.⟦vec-gap-drop_run-loop-start-preserved-goal",
    )

    fun `test a goal of a function in a module of a file`() = check(
        build,
        "sift/src/lib.rt" to "mod size;",
        "sift/src/size.rt" to "pub fn ⟪bin_of(n: usize) {}",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\nx : needs.⟦size-bin_of-needs",
    )

    fun `test a goal of a method`() = check(
        build,
        "sift/src/lib.rt" to "pub struct Vec<T>(T);\nimpl<T> Vec<T> { pub fn ⟪splice(&mut self) {} }\npub fn splice() {}",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.goals as goals\nx : goals.⟦impl-Vec-T-splice-returns-clause-cuts-goal",
    )

    fun `test a goal of a method in a module`() = check(
        build,
        "sift/src/lib.rt" to "pub mod boxed { pub struct Box<T, A>(T, A);\nimpl<T, A> Box<T, A> { pub fn ⟪leak(self) {} } }",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.goals as goals\nx : goals.⟦boxed-impl-Box-T-A-leak-uses",
    )

    fun `test a goal of a trait's method`() = check(
        build,
        "sift/src/lib.rt" to
            "pub trait Iterator { fn nth(&mut self); }\npub struct Rows<D>(D);\npub struct Other;\n" +
            "impl Iterator for Other { fn nth(&mut self) {} }\nimpl<D> Iterator for Rows<D> { fn ⟪nth(&mut self) {} }",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\nx : needs.⟦impl-Iterator-for-Rows-D-nth-returns",
    )

    fun `test a method that the type lacks`() = check(
        build,
        "sift/src/lib.rt" to "pub struct Vec<T>(T);\nimpl<T> Vec<T> { pub fn splice(&mut self) {} }",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.goals as goals\nx : goals.⟦impl-Vec-T-push-returns",
    )

    fun `test a module and a function of one name`() = check(
        build,
        "sift/src/lib.rt" to "pub mod find { pub fn ⟪find() {} }\npub fn find() {}",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\nx : needs.⟦find-find-needs",
    )

    fun `test a function beside a module of its name`() = check(
        build,
        "sift/src/lib.rt" to "pub mod find { pub fn other() {} }\npub fn ⟪find() {}",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\nx : needs.⟦find-returns-goal",
    )

    fun `test a type of the crate's types`() = check(
        build,
        "sift/src/lib.rt" to "pub struct ⟪Held;\npub enum Flow { Continue, Break }",
        "sift/specs/Lib.antt" to "from Rattle.sift.types use ⟦Held, Continue",
    )

    fun `test a variant of the crate's types`() = check(
        build,
        "sift/src/lib.rt" to "pub struct Held;\npub enum Flow { ⟪Continue, Break }",
        "sift/specs/Lib.antt" to "from Rattle.sift.types use Held, ⟦Continue",
    )

    fun `test a goal that is a function's name alone`() = check(
        build,
        "sift/src/lib.rt" to "pub mod run { pub fn ⟪restart() {} }",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.goals as goals\nx = goals.⟦run-restart",
    )

    fun `test a method of a type that has no declaration`() = check(
        build,
        "sift/src/lib.rt" to "pub trait Literal { fn repeated(self); }\nimpl Literal for f32 { fn repeated(self) {} }\nimpl Literal for f64 { fn ⟪repeated(self) {} }",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\nx : needs.⟦impl-Literal-for-f64-repeated-returns-goal",
    )

    fun `test a type of a module in the crate's types`() = check(
        build,
        "sift/src/lib.rt" to "pub mod vec { pub mod block { pub struct ⟪Slots; } }",
        "sift/specs/Lib.antt" to "use Rattle.sift.types as types\nx = types.⟦vec-block-Slots-head.id",
    )

    fun `test the crate's types are the crate`() = check(
        build,
        "sift/src/lib.rt" to "⟪pub struct Held;",
        "sift/specs/Lib.antt" to "use Rattle.sift.⟦types as types",
    )

    fun `test a contract of the crate`() = check(
        build,
        "sift/src/lib.rt" to "pub mod vec { pub fn ⟪slot() {} }",
        "sift/specs/Lib.antt" to "use Rattle.sift.contracts as public\nuse Rattle.sift.crate.contracts as private\nx = public.⟦vec-slot-contract private.⟦vec-slot-contract",
    )

    fun `test a type of a module in a clause`() = check(
        build,
        "sift/src/lib.rt" to "pub mod fmt { pub mod integer { pub enum ⟪Radix { Decimal } } }\npub fn f()\n    ensures { types.⟦fmt-integer-Radix ≡ 0 }\n{}",
    )

    fun `test a variant of a type of a module in a clause`() = check(
        build,
        "sift/src/lib.rt" to "pub mod fmt { pub mod integer { pub enum Radix { ⟪Decimal } } }\npub fn f()\n    ensures { types.fmt-integer-Radix.⟦Decimal ≡ 0 }\n{}",
    )

    fun `test types of a clause names no function`() = check(
        build,
        "sift/src/lib.rt" to "pub mod fmt { pub fn write() {} }\npub fn f()\n    ensures { types.⟦fmt-write ≡ 0 }\n{}",
    )

    fun `test renaming a method rewrites its goals`() {
        myFixture.addFileToProject(build.first, build.second)
        myFixture.addFileToProject("sift/src/lib.rt", "pub mod vec { pub struct Vec<T>(T);\nimpl<T> Vec<T> { pub fn push(&mut self) {} } }")
        myFixture.addFileToProject(
            "sift/proofs/Lib.antt",
            "use Rattle.sift.crate.needs as needs\nfrom Rattle.sift.crate.goals use vec-impl-Vec-T-push-uses\n" +
                "x : needs.vec-impl-Vec-T-push-returns-goal\nx = vec-impl-Vec-T-push-uses",
        )
        myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir("sift/src/lib.rt"))
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("push"))
        myFixture.renameElementAtCaret("append")
        assertEquals(
            "use Rattle.sift.crate.needs as needs\nfrom Rattle.sift.crate.goals use vec-impl-Vec-T-append-uses\n" +
                "x : needs.vec-impl-Vec-T-append-returns-goal\nx = vec-impl-Vec-T-append-uses",
            text("sift/proofs/Lib.antt"),
        )
    }

    fun `test renaming a type rewrites its generated names`() {
        myFixture.addFileToProject(build.first, build.second)
        myFixture.addFileToProject("sift/src/lib.rt", "pub mod vec { pub struct Slots; }\npub fn f()\n    ensures { types.vec-Slots-head ≡ 0 }\n{}")
        myFixture.addFileToProject("sift/specs/Lib.antt", "use Rattle.sift.types as types\nx = types.vec-Slots-head.id")
        myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir("sift/src/lib.rt"))
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("Slots"))
        myFixture.renameElementAtCaret("Cells")
        assertEquals("use Rattle.sift.types as types\nx = types.vec-Cells-head.id", text("sift/specs/Lib.antt"))
        assertEquals("pub mod vec { pub struct Cells; }\npub fn f()\n    ensures { types.vec-Cells-head ≡ 0 }\n{}", text("sift/src/lib.rt"))
    }

    fun `test usages of a method in its goals`() {
        myFixture.addFileToProject(build.first, build.second)
        myFixture.addFileToProject("sift/src/lib.rt", "pub mod vec { pub struct Vec<T>(T);\nimpl<T> Vec<T> { pub fn push(&mut self) {} } }")
        myFixture.addFileToProject("sift/proofs/Lib.antt", "use Rattle.sift.crate.needs as needs\nx : needs.vec-impl-Vec-T-push-returns-goal\ny : needs.vec-impl-Vec-T-pop-returns-goal")
        assertEquals(listOf("sift/proofs/Lib.antt:2"), usages("sift/src/lib.rt", "push"))
    }

    fun `test a library by its own name`() {
        library("antt/lib", "std")
        check(
            build,
            "sift/src/lib.rt" to "",
            "sift/specs/Lib.antt" to "from std.List use ⟦map",
            "antt/lib/src/Lib.antt" to "pub mod List",
            "antt/lib/src/List.antt" to "pub ⟪map : ℕ",
        )
    }

    // Usages and renaming

    private fun usages(path: String, name: String): List<String> {
        val file = psiManager.findFile(myFixture.findFileInTempDir(path))!!
        val element = PsiTreeUtil.collectElementsOfType(file, PsiNamedElement::class.java).first { it.name == name }
        return ReferencesSearch.search(element).findAll().map {
            val where = it.element.containingFile
            val offset = it.element.textOffset + it.rangeInElement.startOffset
            "${where.virtualFile.path.removePrefix("/src/")}:${where.text.substring(0, offset).count { c -> c == '\n' } + 1}"
        }.sorted()
    }

    private fun addCrate() {
        myFixture.addFileToProject(build.first, build.second)
        myFixture.addFileToProject(
            "sift/src/lib.rt",
            "ghost { from Rattle.sift.specs use below as under };\npub fn small(limit: u32) -> u32\n    ensures { result ≡ specs.below limit }\n    ensures { under limit ≡ limit }\n{ limit }",
        )
        myFixture.addFileToProject("sift/specs/Lib.antt", "abbrev pub below : ℕ → ℕ\nbelow n = n")
        myFixture.addFileToProject(
            "sift/proofs/Lib.antt",
            "from Rattle.sift.crate.given use small-given\nfrom Rattle.sift.specs use below\nabbrev pub small : small-given\nsmall = below",
        )
    }

    fun `test usages of a spec in the crate's Rattle`() {
        addCrate()
        assertEquals(
            listOf("sift/proofs/Lib.antt:2", "sift/proofs/Lib.antt:4", "sift/specs/Lib.antt:2", "sift/src/lib.rt:1", "sift/src/lib.rt:3"),
            usages("sift/specs/Lib.antt", "below"),
        )
    }

    fun `test usages of a function in the proofs`() {
        addCrate()
        assertEquals(listOf("sift/proofs/Lib.antt:1", "sift/proofs/Lib.antt:3"), usages("sift/src/lib.rt", "small"))
    }

    fun `test renaming a spec rewrites the clauses`() {
        addCrate()
        myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir("sift/specs/Lib.antt"))
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("below"))
        myFixture.renameElementAtCaret("under_limit")
        myFixture.checkResult("abbrev pub under_limit : ℕ → ℕ\nunder_limit n = n")
        assertEquals(
            "ghost { from Rattle.sift.specs use under_limit as under };\npub fn small(limit: u32) -> u32\n    ensures { result ≡ specs.under_limit limit }\n    ensures { under limit ≡ limit }\n{ limit }",
            text("sift/src/lib.rt"),
        )
        assertEquals(
            "from Rattle.sift.crate.given use small-given\nfrom Rattle.sift.specs use under_limit\nabbrev pub small : small-given\nsmall = under_limit",
            text("sift/proofs/Lib.antt"),
        )
    }

    fun `test renaming a function rewrites what the proofs are given`() {
        addCrate()
        myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir("sift/src/lib.rt"))
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("small"))
        myFixture.renameElementAtCaret("least")
        assertEquals(
            "from Rattle.sift.crate.given use least-given\nfrom Rattle.sift.specs use below\nabbrev pub small : least-given\nsmall = below",
            text("sift/proofs/Lib.antt"),
        )
    }

    fun `test renaming a spec to a word that AnTT reserves`() {
        addCrate()
        myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir("sift/specs/Lib.antt"))
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("below"))
        myFixture.renameElementAtCaret("in")
        myFixture.checkResult("abbrev pub «in» : ℕ → ℕ\n«in» n = n")
        assertTrue(text("sift/src/lib.rt"), "result ≡ specs.«in» limit" in text("sift/src/lib.rt"))
    }
}
