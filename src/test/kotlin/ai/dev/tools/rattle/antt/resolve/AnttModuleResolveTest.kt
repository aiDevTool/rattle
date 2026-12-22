package ai.dev.tools.rattle.antt.resolve

import ai.dev.tools.rattle.antt.project.AnttProjects
import com.intellij.testFramework.LightVirtualFile

/** Names that lead to other files: modules by their paths, and what `use` lines bring. */
class AnttModuleResolveTest : AnttResolveTestBase() {
    // The tree of one library

    fun `test a child of the root`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom ⟦Stock use Coin",
            "shop/src/Stock.antt" to "⟪pub data Coin : Type 0 where\n  penny : Coin",
        )
    }

    fun `test a mod line leads to its file`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nPurse : Type 0\nPurse = ⟦Stock.Coin",
            "shop/src/Stock.antt" to "⟪pub data Coin : Type 0 where\n  penny : Coin",
        )
    }

    fun `test an item of a child`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use ⟦Coin\nPurse : Type 0\nPurse = ⟦Coin",
            "shop/src/Stock.antt" to "pub data ⟪Coin : Type 0 where\n  penny : Coin",
        )
    }

    fun `test a sibling through the library's name`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nmod Till",
            "shop/src/Stock.antt" to "⟪pub data Coin : Type 0 where\n  penny : Coin",
            "shop/src/Till.antt" to "from shop.⟦Stock use Coin",
        )
    }

    fun `test the library's name is its root`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "⟪pub mod Stock\nmod Till",
            "shop/src/Till.antt" to "from ⟦shop.Stock use Coin",
        )
    }

    fun `test a sibling is not in scope below the root`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nmod Till",
            "shop/src/Stock.antt" to "pub data Coin : Type 0 where\n  penny : Coin",
            "shop/src/Till.antt" to "from ⟦Stock use Coin",
        )
    }

    fun `test a module in its own folder`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom ⟦Stock use Coin",
            "shop/src/Stock/Lib.antt" to "⟪pub data Coin : Type 0 where\n  penny : Coin",
        )
    }

    fun `test a grandchild`() {
        library("lib", "mathlib")
        check(
            "lib/src/Lib.antt" to "pub mod Data\nfrom mathlib.Data.⟦Vec use nil",
            "lib/src/Data.antt" to "pub mod Vec",
            "lib/src/Data/Vec.antt" to "⟪pub nil : ℕ",
        )
    }

    fun `test a child of a child from the child`() {
        library("lib", "mathlib")
        check(
            "lib/src/Lib.antt" to "pub mod Data",
            "lib/src/Data.antt" to "pub mod Vec\nfrom Vec use ⟦nil",
            "lib/src/Data/Vec.antt" to "pub ⟪nil : ℕ",
        )
    }

    fun `test a child of a module in its own folder`() {
        library("lib", "mathlib")
        check(
            "lib/src/Lib.antt" to "pub mod Data",
            "lib/src/Data/Lib.antt" to "pub mod Vec\nfrom Vec use ⟦nil",
            "lib/src/Data/Vec.antt" to "pub ⟪nil : ℕ",
        )
    }

    fun `test a middle name of a path`() {
        library("lib", "mathlib")
        check(
            "lib/src/Lib.antt" to "pub mod Data\nfrom mathlib.⟦Data.Vec use nil",
            "lib/src/Data.antt" to "⟪pub mod Vec",
            "lib/src/Data/Vec.antt" to "pub nil : ℕ",
        )
    }

    fun `test a module that is missing`() {
        library("shop", "shop")
        check("shop/src/Lib.antt" to "from shop.⟦Nothing use x\nfrom shop.Nothing use ⟦x")
    }

    fun `test a file outside any library`() = check("loose/Scratch.antt" to "from ⟦std.List use ⟦map")

    // Items

    fun `test a constructor on a use line`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use Coin, ⟦penny\nsmall : Coin\nsmall = ⟦penny",
            "shop/src/Stock.antt" to "pub data Coin : Type 0 where\n  ⟪penny : Coin",
        )
    }

    fun `test a constructor behind its type on a use line`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use Coin.⟦penny\nsmall : ℕ\nsmall = ⟦penny",
            "shop/src/Stock.antt" to "pub data Coin : Type 0 where\n  ⟪penny : Coin",
        )
    }

    fun `test a type before a dot on a use line`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use ⟦Coin.penny",
            "shop/src/Stock.antt" to "pub data ⟪Coin : Type 0 where\n  penny : Coin",
        )
    }

    fun `test a type that only leads to its member brings no name`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use Coin.penny\nPurse : Type 0\nPurse = ⟦Coin",
            "shop/src/Stock.antt" to "pub data Coin : Type 0 where\n  penny : Coin",
        )
    }

    fun `test a record's field on a use line`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use Pos.⟦val",
            "shop/src/Stock.antt" to "pub record Pos : Type 0 where\n  ⟪val : ℕ",
        )
    }

    fun `test an item under a new name`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use ⟦Coin as Money\nPurse : Type 0\nPurse = ⟦Money",
            "shop/src/Stock.antt" to "pub data ⟪Coin : Type 0 where\n  penny : Coin",
        )
    }

    fun `test the old name is gone after as`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use Coin as Money\nPurse : Type 0\nPurse = ⟦Coin",
            "shop/src/Stock.antt" to "pub data Coin : Type 0 where\n  penny : Coin",
        )
    }

    fun `test an operator on a use line`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Sums\nfrom Sums use ⟦◌+◌\ntwo : ℕ\ntwo = one ⟦+ one",
            "shop/src/Sums.antt" to "pub ⟪◌+◌ : ℕ → ℕ → ℕ",
        )
    }

    fun `test a list on indented lines`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use\n    Coin, penny,\n    ⟦pound\nbig : Coin\nbig = ⟦pound",
            "shop/src/Stock.antt" to "pub data Coin : Type 0 where\n  penny : Coin\n  ⟪pound : Coin",
        )
    }

    fun `test an item that is missing`() {
        library("shop", "shop")
        check(
            "shop/src/Lib.antt" to "pub mod Stock\nfrom Stock use ⟦Note\nx : ⟦Note",
            "shop/src/Stock.antt" to "pub data Coin : Type 0 where\n  penny : Coin",
        )
    }

    // Modules as names

    fun `test a module brought by use`() {
        library("lib", "mathlib")
        check(
            "lib/src/Lib.antt" to "pub mod Data\nuse mathlib.Data.Vec\nempty : ℕ\nempty = ⟦Vec.nil",
            "lib/src/Data.antt" to "pub mod Vec",
            "lib/src/Data/Vec.antt" to "⟪pub nil : ℕ",
        )
    }

    fun `test a name behind a module brought by use`() {
        library("lib", "mathlib")
        check(
            "lib/src/Lib.antt" to "pub mod Data\nuse mathlib.Data.Vec\nempty : ℕ\nempty = Vec.⟦nil",
            "lib/src/Data.antt" to "pub mod Vec",
            "lib/src/Data/Vec.antt" to "pub ⟪nil : ℕ",
        )
    }

    fun `test a module under a new name`() {
        library("lib", "mathlib")
        check(
            "lib/src/Lib.antt" to "pub mod Data\nuse mathlib.Data.Vec as V\nempty : ℕ\nempty = V.⟦nil",
            "lib/src/Data.antt" to "pub mod Vec",
            "lib/src/Data/Vec.antt" to "pub ⟪nil : ℕ",
        )
    }

    fun `test a new name of a module leads to its file`() {
        library("lib", "mathlib")
        check(
            "lib/src/Lib.antt" to "pub mod Data\nuse mathlib.Data.Vec as V\nempty : ℕ\nempty = ⟦V.nil",
            "lib/src/Data.antt" to "pub mod Vec",
            "lib/src/Data/Vec.antt" to "⟪pub nil : ℕ",
        )
    }

    fun `test the module's own name is gone after as`() {
        library("lib", "mathlib")
        check(
            "lib/src/Lib.antt" to "pub mod Data\nuse mathlib.Data.Vec as V\nempty : ℕ\nempty = ⟦Vec.nil",
            "lib/src/Data.antt" to "pub mod Vec",
            "lib/src/Data/Vec.antt" to "pub nil : ℕ",
        )
    }

    fun `test a path that begins with another line's name`() {
        library("lib", "mathlib")
        check(
            "lib/src/Lib.antt" to "pub mod Data\nuse mathlib.Data as Q\nfrom Q.⟦Vec use nil",
            "lib/src/Data.antt" to "pub mod Vec",
            "lib/src/Data/Vec.antt" to "⟪pub nil : ℕ",
        )
    }

    fun `test a line's own name is no candidate for its first name`() {
        library("lib", "store")
        check(
            "lib/src/Lib.antt" to "⟪pub mod X\nuse ⟦store.X as store",
            "lib/src/X.antt" to "pub x : ℕ",
        )
    }

    fun `test a module and a type of one spelling`() {
        library("lib", "c")
        check(
            "lib/src/Lib.antt" to "pub mod List\nuse c.List\nfrom c.List use List\nlen : ⟦List → ℕ",
            "lib/src/List.antt" to "pub data ⟪List : Type 0 where\n  nil : List",
        )
    }

    fun `test a member of a type comes with the module's names`() {
        library("lib", "c")
        check(
            "lib/src/Lib.antt" to "pub mod List\nuse c.List\nfrom c.List use List\nempty : List\nempty = List.⟦nil",
            "lib/src/List.antt" to "pub data List : Type 0 where\n  ⟪nil : List",
        )
    }

    // Passing on

    fun `test a name that a module passes on`() {
        library("lib", "c")
        check(
            "lib/src/Lib.antt" to "pub mod Set\nfrom c.Set use ⟦card",
            "lib/src/Set.antt" to "mod Basic\npub from Basic use card",
            "lib/src/Set/Basic.antt" to "pub ⟪card : ℕ",
        )
    }

    fun `test a name that a module passes on under a new name`() {
        library("lib", "c")
        check(
            "lib/src/Lib.antt" to "pub mod Set\nfrom c.Set use ⟦size",
            "lib/src/Set.antt" to "mod Basic\npub from Basic use card as size",
            "lib/src/Set/Basic.antt" to "pub ⟪card : ℕ",
        )
    }

    fun `test a module that a module passes on`() {
        library("lib", "c")
        check(
            "lib/src/Lib.antt" to "pub mod Data\npub use c.Data.Nat\nmod Other",
            "lib/src/Data.antt" to "pub mod Nat",
            "lib/src/Data/Nat.antt" to "pub ⟪add : ℕ",
            "lib/src/Other.antt" to "from c.Nat use ⟦add",
        )
    }

    fun `test a glob of a child`() {
        library("lib", "c")
        check(
            "lib/src/Lib.antt" to "pub mod Set\nfrom c.Set use ⟦card",
            "lib/src/Set.antt" to "mod Basic\npub from Basic use *",
            "lib/src/Set/Basic.antt" to "pub ⟪card : ℕ",
        )
    }

    fun `test a glob's name in a term`() {
        library("lib", "c")
        check(
            "lib/src/Lib.antt" to "pub mod Set",
            "lib/src/Set.antt" to "mod Basic\nfrom Basic use *\ntwice : ℕ\ntwice = ⟦card",
            "lib/src/Set/Basic.antt" to "pub ⟪card : ℕ",
        )
    }

    fun `test a declared name covers a glob's`() {
        library("lib", "c")
        check(
            "lib/src/Lib.antt" to "pub mod Set",
            "lib/src/Set.antt" to "mod Basic\nfrom Basic use *\n⟪card : ℕ\ntwice : ℕ\ntwice = ⟦card",
            "lib/src/Set/Basic.antt" to "pub card : ℕ",
        )
    }

    fun `test lines that lead through one another end`() {
        library("lib", "c")
        check(
            "lib/src/Lib.antt" to "pub mod A\npub mod B",
            "lib/src/A.antt" to "pub from c.B use ⟦x",
            "lib/src/B.antt" to "pub from c.A use ⟦x",
        )
    }

    // Other libraries

    fun `test a mounted library`() {
        library("app", "app", mapOf("std" to "../lib"))
        library("lib", "std")
        check(
            "app/src/Lib.antt" to "from std.⟦List use map",
            "lib/src/Lib.antt" to "pub mod List",
            "lib/src/List.antt" to "⟪pub map : ℕ",
        )
    }

    fun `test an item of a mounted library`() {
        library("app", "app", mapOf("std" to "../lib"))
        library("lib", "std")
        check(
            "app/src/Lib.antt" to "from std.List use ⟦map\ntwice : ℕ\ntwice = ⟦map",
            "lib/src/Lib.antt" to "pub mod List",
            "lib/src/List.antt" to "pub ⟪map : ℕ",
        )
    }

    fun `test a mount's name is the library's root`() {
        library("app", "app", mapOf("std" to "../lib"))
        library("lib", "std")
        check(
            "app/src/Lib.antt" to "from ⟦std.List use map",
            "lib/src/Lib.antt" to "⟪pub mod List",
            "lib/src/List.antt" to "pub map : ℕ",
        )
    }

    fun `test a library mounted under another name`() {
        library("app", "app", mapOf("base" to "../lib"))
        library("lib", "std")
        check(
            "app/src/Lib.antt" to "from base.List use ⟦map",
            "lib/src/Lib.antt" to "pub mod List",
            "lib/src/List.antt" to "pub ⟪map : ℕ",
        )
    }

    fun `test a mount at a path with dots`() {
        library("app", "app", mapOf("Rattle.c.specs" to "../c-specs"))
        library("c-specs", "CSpecs")
        check(
            "app/src/Lib.antt" to "from Rattle.c.specs.Lemmas use ⟦swap",
            "c-specs/src/Lib.antt" to "pub mod Lemmas",
            "c-specs/src/Lemmas.antt" to "pub ⟪swap : ℕ",
        )
    }

    fun `test the names on the way to a mount`() {
        library("app", "app", mapOf("Rattle.c.specs" to "../c-specs"))
        library("c-specs", "CSpecs")
        check(
            "app/src/Lib.antt" to "from ⟦Rattle.⟦c.⟦specs use swap",
            "c-specs/src/Lib.antt" to "⟪pub swap : ℕ",
        )
    }

    fun `test the longest mount wins`() {
        library("app", "app", mapOf("Rattle" to "../one", "Rattle.c" to "../two"))
        library("one", "One")
        library("two", "Two")
        check(
            "app/src/Lib.antt" to "from Rattle.c use ⟦x",
            "one/src/Lib.antt" to "pub x : ℕ",
            "two/src/Lib.antt" to "pub ⟪x : ℕ",
        )
    }

    fun `test a library that is not mounted`() {
        library("app", "app")
        library("lib", "std")
        check(
            "app/src/Lib.antt" to "from ⟦std.List use ⟦map",
            "lib/src/Lib.antt" to "pub mod List",
            "lib/src/List.antt" to "pub map : ℕ",
        )
    }

    fun `test a child covers a library of its name`() {
        library("app", "app", mapOf("store" to "../lib"))
        library("lib", "store")
        check(
            "app/src/Lib.antt" to "mod store\nfrom ⟦store use x",
            "app/src/store.antt" to "⟪pub x : ℕ",
            "lib/src/Lib.antt" to "pub x : ℕ",
        )
    }

    fun `test package reaches the library that a child covers`() {
        library("app", "app", mapOf("store" to "../lib"))
        library("lib", "store")
        check(
            "app/src/Lib.antt" to "mod store\nfrom package.⟦store use x",
            "app/src/store.antt" to "pub x : ℕ",
            "lib/src/Lib.antt" to "⟪pub x : ℕ",
        )
    }

    fun `test sources in another folder`() {
        library("x86", "X86Example", src = "X86Example")
        check(
            "x86/X86Example/Lib.antt" to "pub mod Steps\nfrom X86Example.Steps use ⟦step",
            "x86/X86Example/Steps.antt" to "pub ⟪step : ℕ",
        )
    }

    fun `test sources beside the project file`() {
        library("scratch", "scratch", src = ".")
        check(
            "scratch/Lib.antt" to "mod X\nfrom X use ⟦x",
            "scratch/X.antt" to "pub ⟪x : ℕ",
        )
    }

    fun `test a mounted library's mounts are not this one's`() {
        library("app", "app", mapOf("mid" to "../mid"))
        library("mid", "mid", mapOf("std" to "../lib"))
        library("lib", "std")
        check(
            "app/src/Lib.antt" to "from ⟦std.List use map",
            "mid/src/Lib.antt" to "from std.List use map",
            "lib/src/Lib.antt" to "pub mod List",
            "lib/src/List.antt" to "pub map : ℕ",
        )
    }

    // The project file

    fun `test a project file's text`() {
        val folder = LightVirtualFile("folder")
        val library = AnttProjects.parse(
            folder,
            """{"name": "X86Example", "src": "X86Example", "mounts": {"X86": "../antt", "Rattle.c.specs": "m/c"}, "native-extensions": ["nat"]}""",
        )!!
        assertEquals("X86Example", library.name)
        assertEquals("X86Example", library.sourcePath)
        assertEquals(mapOf(listOf("X86") to "../antt", listOf("Rattle", "c", "specs") to "m/c"), library.mounts)
    }

    fun `test a project file with a name alone`() {
        val library = AnttProjects.parse(LightVirtualFile("folder"), """{"name": "std"}""")!!
        assertEquals("src", library.sourcePath)
        assertTrue(library.mounts.isEmpty())
    }

    fun `test a project file that is no project`() {
        val folder = LightVirtualFile("folder")
        assertNull(AnttProjects.parse(folder, ""))
        assertNull(AnttProjects.parse(folder, "{"))
        assertNull(AnttProjects.parse(folder, "[1, 2]"))
        assertNull(AnttProjects.parse(folder, """{"mounts": {}}"""))
        assertNull(AnttProjects.parse(folder, """{"name": 7}"""))
    }

    fun `test a module's whole name`() {
        library("lib", "mathlib")
        val root = myFixture.addFileToProject("lib/src/Lib.antt", "pub mod Data")
        val data = myFixture.addFileToProject("lib/src/Data/Lib.antt", "pub mod Vec")
        val vec = myFixture.addFileToProject("lib/src/Data/Vec.antt", "")
        val loose = myFixture.addFileToProject("elsewhere/Loose.antt", "")
        assertEquals("mathlib", AnttProjects.moduleName(root.virtualFile))
        assertEquals("mathlib.Data", AnttProjects.moduleName(data.virtualFile))
        assertEquals("mathlib.Data.Vec", AnttProjects.moduleName(vec.virtualFile))
        assertNull(AnttProjects.moduleName(loose.virtualFile))
    }

    fun `test a project file that changes`() {
        library("app", "app", mapOf("std" to "../lib"))
        library("lib", "std")
        myFixture.addFileToProject("lib/src/Lib.antt", "pub x : ℕ")
        val file = myFixture.addFileToProject("app/src/Lib.antt", "from std use x")
        val offset = file.text.indexOf("std")
        assertEquals(1, targets(file, offset).size)
        val json = myFixture.findFileInTempDir("app/antt-project.json")
        com.intellij.openapi.application.runWriteAction { com.intellij.openapi.vfs.VfsUtil.saveText(json, "{\"name\": \"app\"}") }
        psiManager.dropPsiCaches()
        assertEmpty(targets(file, offset))
    }
}
