package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.inspections.AnttUnresolvedImportInspection
import ai.dev.tools.rattle.ide.inspections.RattleMissingModuleFileInspection
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** What an import or a `mod` line names and is not there. */
class RattleUnresolvedInspectionsTest : BasePlatformTestCase() {
    private fun library(folder: String, name: String) {
        myFixture.addFileToProject("$folder/antt-project.json", "{\"name\": \"$name\"}")
    }

    /** Adds the files, opens the last one and compares what is reported with its marks. */
    private fun check(vararg files: Pair<String, String>) {
        myFixture.enableInspections(AnttUnresolvedImportInspection(), RattleMissingModuleFileInspection())
        for ((path, text) in files.dropLast(1)) myFixture.addFileToProject(path, text)
        val (path, text) = files.last()
        val file = myFixture.addFileToProject(path, text)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.checkHighlighting(true, false, false)
    }

    private fun unknown(message: String, text: String) = "<error descr=\"$message\">$text</error>"

    // AnTT's use lines

    fun `test a name that a module lacks`() {
        library("shop", "shop")
        check(
            "shop/src/Stock.antt" to "pub count : ℕ\npub price : ℕ",
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use count, ${unknown("No 'cost' in module 'Stock'", "cost")}, price\n",
        )
    }

    fun `test a module that a module lacks`() {
        library("shop", "shop")
        check(
            "shop/src/Stock.antt" to "pub count : ℕ",
            "shop/src/Lib.antt" to "pub mod Stock\nfrom shop.Stock.${unknown("No module 'Deep' in 'shop.Stock'", "Deep")} use count\n",
        )
    }

    fun `test a module that a library lacks`() {
        library("shop", "shop")
        check(
            "shop/src/Stock.antt" to "pub count : ℕ",
            "shop/src/Lib.antt" to "pub mod Stock\nuse shop.${unknown("No module 'Stick' in 'shop'", "Stick")}\nuse shop.Stock\n",
        )
    }

    fun `test nothing is said of an unknown library`() {
        library("shop", "shop")
        check("shop/src/Lib.antt" to "from Prim.Native.Nat use suc, zero\nfrom elsewhere.Deep use a\nuse another\n")
    }

    fun `test names that are there`() {
        library("shop", "shop")
        check(
            "shop/src/Stock.antt" to "pub count : ℕ\ndata Kind : Type 0 where\n  small : Kind\n  large : Kind\npub infixl 50 ◌+◌\n",
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use count, Kind, small, large as big\nfrom shop.Stock use *\n",
        )
    }

    fun `test a name that comes through a module that passes all on`() {
        library("shop", "shop")
        check(
            "shop/src/Stock.antt" to "pub count : ℕ",
            "shop/src/All.antt" to "pub from shop.Stock use *\npub own : ℕ",
            "shop/src/Lib.antt" to "pub mod Stock\npub mod All\nfrom All use count, own, ${unknown("No 'other' in module 'All'", "other")}\n",
        )
    }

    fun `test nothing is said of a module that passes on an unknown one`() {
        library("shop", "shop")
        check(
            "shop/src/All.antt" to "pub from elsewhere.Stock use *\npub own : ℕ",
            "shop/src/Lib.antt" to "pub mod All\nfrom All use count, own, other\n",
        )
    }

    fun `test nothing is said of a module that passes on one that passes on an unknown one`() {
        library("shop", "shop")
        check(
            "shop/src/Inner.antt" to "pub from elsewhere.Stock use *",
            "shop/src/All.antt" to "pub from shop.Inner use *\npub own : ℕ",
            "shop/src/Lib.antt" to "pub mod All\npub mod Inner\nfrom All use count\n",
        )
    }

    fun `test a name that a module passes on from an unknown library is there`() {
        library("shop", "shop")
        check(
            "shop/src/Stock.antt" to "pub from elsewhere.Deep use count\npub own : ℕ",
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use count, own, ${unknown("No 'other' in module 'Stock'", "other")}\n",
        )
    }

    fun `test modules that pass each other on`() {
        library("shop", "shop")
        check(
            "shop/src/A.antt" to "pub from shop.B use *\npub a : ℕ",
            "shop/src/B.antt" to "pub from shop.A use *\npub b : ℕ",
            "shop/src/Lib.antt" to "pub mod A\npub mod B\nfrom A use a, b, ${unknown("No 'c' in module 'A'", "c")}\n",
        )
    }

    // Rattle's ghost items and specs

    private val build = "sift/BUILD.bazel" to "rattle_library(name = \"sift\")"

    fun `test a name that a ghost item's module lacks`() {
        library("antt/lib/native", "native")
        check(
            build,
            "antt/lib/native/src/Lib.antt" to "pub mod List",
            "antt/lib/native/src/List.antt" to "pub item : ℕ → ℕ",
            "sift/src/lib.rt" to "ghost { from native.List use item };\nghost { from native.List use ${unknown("No 'thing' in module 'native.List'", "thing")} };\n",
        )
    }

    fun `test a module that a ghost item's library lacks`() {
        library("antt/lib/native", "native")
        check(
            build,
            "antt/lib/native/src/Lib.antt" to "pub mod List",
            "antt/lib/native/src/List.antt" to "pub item : ℕ → ℕ",
            "sift/src/lib.rt" to "ghost { from native.${unknown("No module 'Lost' in 'native'", "Lost")} use item };\n",
        )
    }

    fun `test nothing is said of a ghost item of an unknown library`() = check(
        build,
        "sift/src/lib.rt" to "ghost { from native.List use item };\nghost { from Rattle.core.specs use a as b };\n",
    )

    fun `test a ghost item with a new name`() {
        library("antt/lib/native", "native")
        check(
            build,
            "antt/lib/native/src/Lib.antt" to "pub mod List",
            "antt/lib/native/src/List.antt" to "pub get_elem? : ℕ → ℕ",
            "sift/src/lib.rt" to "ghost { from native.List use get_elem? as item_at, ${unknown("No 'set' in module 'native.List'", "set")} as put };\n",
        )
    }

    fun `test a name that the crate's specs lack`() = check(
        build,
        "sift/specs/Lib.antt" to "abbrev pub below : ℕ → ℕ",
        "sift/src/lib.rt" to "pub fn small(limit: u32) -> u32\n" +
            "    ensures { result ≡ specs.below limit }\n" +
            "    ensures { result ≡ specs.${unknown("No 'above' in the crate's specs", "above")} limit }\n{ limit }\n",
    )

    fun `test a name of a module of the specs`() = check(
        build,
        "sift/specs/Lib.antt" to "pub mod linux",
        "sift/specs/linux.antt" to "pub request : ℕ → Type 0",
        "sift/src/lib.rt" to "pub fn write(n: u32)\n    requires { specs.linux.request n }\n    requires { specs.${unknown("No 'bsd' in the crate's specs", "bsd")}.request n }\n{}\n",
    )

    fun `test nothing is said of specs that pass on an unknown module`() = check(
        build,
        "sift/specs/Lib.antt" to "pub from Rattle.core.specs.Text use *\nabbrev pub below : ℕ → ℕ",
        "sift/src/lib.rt" to "pub fn small(limit: u32)\n    ensures { specs.above limit }\n{}\n",
    )

    fun `test nothing is said of a crate with no specs`() = check(
        build,
        "sift/src/lib.rt" to "pub fn small(limit: u32)\n    ensures { specs.above limit }\n{}\n",
    )

    fun `test a parameter's field is no name of the specs`() = check(
        build,
        "sift/specs/Lib.antt" to "abbrev pub below : ℕ → ℕ",
        "sift/src/lib.rt" to "pub fn small(specs: &u32, limit: u32)\n    ensures { limit.above ≡ limit }\n{}\n",
    )

    fun `test two crates of one name each mean their own proofs`() {
        for (place in listOf("numbers", "threads")) {
            myFixture.addFileToProject("tests/$place/ring/BUILD.bazel", "rattle_library(name = \"ring\")")
            myFixture.addFileToProject("tests/$place/ring/src/lib.rt", "")
        }
        myFixture.addFileToProject("tests/numbers/ring/proofs/Lib.antt", "pub mod Sums")
        myFixture.addFileToProject("tests/numbers/ring/proofs/Sums.antt", "pub total : ℕ")
        myFixture.addFileToProject("tests/threads/ring/proofs/Counters.antt", "pub kept : ℕ")
        check(
            "tests/threads/ring/proofs/Lib.antt" to "pub mod Counters\nfrom Rattle.ring.crate.proofs.Counters use kept\n" +
                "from Rattle.ring.crate.proofs.${unknown("No module 'Sums' in 'Rattle.ring.crate.proofs'", "Sums")} use total\n",
        )
    }

    // mod Name

    private fun noAnttFile(name: String) =
        "<error descr=\"No file for module '$name': neither '$name.antt' nor '$name/Lib.antt'\">$name</error>"

    private fun checkAntt(vararg files: Pair<String, String>) {
        myFixture.enableInspections(ai.dev.tools.rattle.ide.inspections.AnttMissingModuleFileInspection())
        for ((path, text) in files.dropLast(1)) myFixture.addFileToProject(path, text)
        val file = myFixture.addFileToProject(files.last().first, files.last().second)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.checkHighlighting(true, false, false)
    }

    fun `test an AnTT module without its file`() {
        library("shop", "shop")
        checkAntt(
            "shop/src/Stock.antt" to "pub count : ℕ",
            "shop/src/Folder/Lib.antt" to "pub count : ℕ",
            "shop/src/Lib.antt" to "pub mod Stock\nmod Folder\npub mod ${noAnttFile("Lost")}\nmod Inner where\n  pub x : ℕ\n",
        )
    }

    fun `test an AnTT module of a file that is no root`() {
        library("shop", "shop")
        checkAntt(
            "shop/src/Lib.antt" to "pub mod Stock",
            "shop/src/Stock/Shelf.antt" to "pub count : ℕ",
            "shop/src/Stock.antt" to "pub mod Shelf\npub mod ${noAnttFile("Lost")}\n",
        )
    }

    fun `test the head of a proofs file is no module to find`() = checkAntt(
        build,
        "sift/src/lib.rt" to "",
        "sift/proofs/Nodes.antt" to "pub x : ℕ",
        "sift/proofs/Lib.antt" to "from RattleGenerated.Prelude use ThisTarget\nmod proofs ⦃this_target : ThisTarget⦄ where\n\npub mod Nodes\npub mod ${noAnttFile("Trees")}\n",
    )

    fun `test the fix makes the AnTT file`() {
        library("shop", "shop")
        myFixture.enableInspections(ai.dev.tools.rattle.ide.inspections.AnttMissingModuleFileInspection())
        myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Stock\n")
        val file = myFixture.addFileToProject("shop/src/Stock.antt", "pub mod She<caret>lf\n")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.launchAction(myFixture.getAllQuickFixes().single { it.text == "Create file 'Shelf.antt'" })
        assertNotNull(myFixture.findFileInTempDir("shop/src/Stock/Shelf.antt"))
        myFixture.checkHighlighting(true, false, false)
    }

    // mod name;

    private fun noFile(name: String) =
        "<error descr=\"No file for module '$name': neither '$name.rt' nor '$name/mod.rt'\">$name</error>"

    fun `test a module without its file`() = check(
        build,
        "sift/src/found.rt" to "",
        "sift/src/folder/mod.rt" to "",
        "sift/src/lib.rt" to "mod found;\nmod folder;\nmod ${noFile("lost")};\nmod inline {}\n",
    )

    fun `test a module of a file that is no root`() = check(
        build,
        "sift/src/lib.rt" to "mod outer;",
        "sift/src/outer/inner.rt" to "",
        "sift/src/outer.rt" to "mod inner;\nmod ${noFile("lost")};\n",
    )

    fun `test a module in a module`() = check(
        build,
        "sift/src/outer/inner.rt" to "",
        "sift/src/lib.rt" to "mod outer {\n    mod inner;\n    mod ${noFile("lost")};\n}\n",
    )

    fun `test a module of the Rust dialect`() = check(
        build,
        "sift/src/old.rs" to "",
        "sift/src/older/mod.rs" to "",
        "sift/src/lib.rt" to "mod old;\nmod older;\n",
    )

    fun `test a module with a path`() = check(
        build,
        "sift/src/other/place.rt" to "",
        "sift/src/lib.rt" to "#[path = \"other/place.rt\"]\nmod here;\n#[path = \"other/nowhere.rt\"]\nmod <error descr=\"No file at the path of module 'there'\">there</error>;\n",
    )

    fun `test the fix makes the file`() {
        myFixture.enableInspections(RattleMissingModuleFileInspection())
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        val file = myFixture.addFileToProject("sift/src/lib.rt", "mod lo<caret>st;\n")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val fix = myFixture.getAllQuickFixes().single { it.text == "Create file 'lost.rt'" }
        myFixture.launchAction(fix)
        assertNotNull(myFixture.findFileInTempDir("sift/src/lost.rt"))
        myFixture.checkHighlighting(true, false, false)
    }

    fun `test the fix makes the folder too`() {
        myFixture.enableInspections(RattleMissingModuleFileInspection())
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        myFixture.addFileToProject("sift/src/lib.rt", "mod outer;\n")
        val file = myFixture.addFileToProject("sift/src/outer.rt", "mod in<caret>ner;\n")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.launchAction(myFixture.getAllQuickFixes().single { it.text == "Create file 'inner.rt'" })
        assertNotNull(myFixture.findFileInTempDir("sift/src/outer/inner.rt"))
    }
}
