package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.navigation.RattleGotoClassContributor
import ai.dev.tools.rattle.ide.navigation.RattleGotoContributorBase
import ai.dev.tools.rattle.ide.navigation.RattleGotoSuperHandler
import ai.dev.tools.rattle.ide.navigation.RattleGotoSymbolContributor
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtNamedElementImpl
import ai.dev.tools.rattle.resolve.RtCrates
import com.intellij.navigation.NavigationItem
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.indexing.FindSymbolParameters

class RattleNavigationTest : BasePlatformTestCase() {
    private fun addCrate() {
        myFixture.addFileToProject("shapes/BUILD.bazel", "rattle_library(name = \"shapes\")")
        myFixture.addFileToProject(
            "shapes/src/lib.rt",
            """
            pub mod round;
            pub struct Point { x: u8, y: u8 }
            pub enum Light { On, Off }
            pub trait Area { fn area(&self) -> u8; }
            pub type Pair = (u8, u8);
            const LIMIT: u8 = 9;
            static COUNT: u8 = 0;
            macro_rules! make { () => {}; }
            fn helper() { let local = 1; }
            impl Point { pub fn new() -> Point { todo!() } }
            mod inner { pub fn deep() {} }
            """.trimIndent(),
        )
        myFixture.addFileToProject("shapes/src/round.rt", "pub struct Circle { r: u8 }\nimpl super::Area for Circle { fn area(&self) -> u8 { 0 } }")
    }

    private fun names(contributor: RattleGotoContributorBase): List<String> {
        val found = ArrayList<String>()
        contributor.processNames({ found += it; true }, GlobalSearchScope.allScope(project), null)
        // The index may still hold the names of files that are gone, which lead to nothing.
        return found.filter { elements(contributor, it).isNotEmpty() }.sorted()
    }

    private fun elements(contributor: RattleGotoContributorBase, name: String): List<NavigationItem> {
        val found = ArrayList<NavigationItem>()
        contributor.processElementsWithName(name, { found += it; true }, FindSymbolParameters.wrap(name, project, false))
        return found
    }

    fun `test go to class lists the types`() {
        addCrate()
        assertEquals(listOf("Area", "Circle", "Light", "Pair", "Point"), names(RattleGotoClassContributor()))
    }

    fun `test go to symbol lists the items`() {
        addCrate()
        assertEquals(
            listOf(
                "Area", "COUNT", "Circle", "LIMIT", "Light", "Off", "On", "Pair", "Point", "area", "deep", "helper", "inner",
                "make", "new", "r", "round", "x", "y",
            ),
            names(RattleGotoSymbolContributor()),
        )
    }

    fun `test go to class finds a type`() {
        addCrate()
        val contributor = RattleGotoClassContributor()
        val found = elements(contributor, "Circle").single()
        assertEquals("Circle", found.name)
        assertEquals("(in shapes::round)", found.presentation!!.locationString)
        assertEquals("shapes::round::Circle", contributor.getQualifiedName(found))
        assertEquals("::", contributor.qualifiedNameSeparator)
        assertEmpty(elements(contributor, "helper"))
        assertEmpty(elements(contributor, "Nothing"))
    }

    fun `test go to symbol finds each of a name`() {
        addCrate()
        val contributor = RattleGotoSymbolContributor()
        // The trait's method and the impl's.
        assertEquals(
            listOf("shapes::area", "shapes::round::area"),
            elements(contributor, "area").map { contributor.getQualifiedName(it) }.sortedBy { it },
        )
        assertEquals("shapes::inner::deep", contributor.getQualifiedName(elements(contributor, "deep").single()))
        assertEquals("shapes::new", contributor.getQualifiedName(elements(contributor, "new").single()))
        assertEmpty(elements(contributor, "local"))
    }

    fun `test the path of a module`() {
        addCrate()
        val files = listOf("shapes/src/lib.rt", "shapes/src/round.rt").map { myFixture.findFileInTempDir(it)!! }
            .map { psiManager.findFile(it)!! }
        assertEquals("shapes", RtCrates.modulePath(files[0]))
        assertEquals("shapes::round", RtCrates.modulePath(files[1]))
        val loose = myFixture.addFileToProject("notes/scratch.rt", "fn f() {}")
        assertNull(RtCrates.modulePath(loose))
    }

    private val traits = """
        trait Area {
            const SIDES: u8;
            type Unit;
            fn area(&self) -> u8;
            fn double(&self) -> u8 { self.area() * 2 }
        }
        trait Lonely { fn alone(&self); }
        struct Square;
        struct Circle;
        impl Area for Square {
            const SIDES: u8 = 4;
            type Unit = u8;
            fn area(&self) -> u8 { 1 }
        }
        impl Area for Circle {
            const SIDES: u8 = 0;
            type Unit = u8;
            fn area(&self) -> u8 { 3 }
            fn double(&self) -> u8 { 6 }
        }
        impl Square { fn area_of(&self) -> u8 { 0 } }
    """.trimIndent()

    private fun named(name: String, index: Int = 0): RtNamedElement =
        PsiTreeUtil.collectElementsOfType(myFixture.file, RtNamedElement::class.java).filter { it.name == name }[index]

    private fun describe(element: PsiElement): String = when (element) {
        is RtImplItem -> element.presentableText
        is RtNamedElementImpl -> "${element.name} of ${(element.parent?.parent as? RtImplItem)?.presentableText ?: element.parent?.parent?.let { (it as? RtNamedElement)?.name }}"
        else -> element.text
    }

    private fun implementations(element: PsiElement): List<String> =
        DefinitionsScopedSearch.search(element).findAll().sortedBy { it.textOffset }.map(::describe)

    fun `test a trait's impls`() {
        myFixture.configureByText("lib.rt", traits)
        assertEquals(listOf("impl Area for Square", "impl Area for Circle"), implementations(named("Area")))
        assertEmpty(implementations(named("Lonely")))
        assertEmpty(implementations(named("Square")))
    }

    fun `test the impls of a trait's members`() {
        myFixture.configureByText("lib.rt", traits)
        assertEquals(listOf("area of impl Area for Square", "area of impl Area for Circle"), implementations(named("area")))
        assertEquals(listOf("double of impl Area for Circle"), implementations(named("double")))
        assertEquals(listOf("SIDES of impl Area for Square", "SIDES of impl Area for Circle"), implementations(named("SIDES")))
        assertEquals(listOf("Unit of impl Area for Square", "Unit of impl Area for Circle"), implementations(named("Unit")))
        assertEmpty(implementations(named("alone")))
        assertEmpty(implementations(named("area_of")))
    }

    fun `test impls in other files`() {
        myFixture.addFileToProject("src/more.rt", "struct Dot;\nimpl crate::Area for Dot { fn area(&self) -> u8 { 0 } }")
        myFixture.addFileToProject("src/other.rt", "trait Area { fn area(&self); }\nstruct Blob;\nimpl Area for Blob { fn area(&self) {} }")
        val root = myFixture.addFileToProject("src/lib.rt", "mod more;\nmod other;\npub trait Area { fn area(&self) -> u8; }")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        assertEquals(listOf("impl crate::Area for Dot"), implementations(named("Area")))
        assertEquals(listOf("area of impl crate::Area for Dot"), implementations(named("area")))
    }

    private fun superAt(marker: String): String? {
        val offset = myFixture.file.text.indexOf(marker)
        check(offset >= 0)
        return RattleGotoSuperHandler.target(myFixture.file, offset)?.let(::describe)
    }

    fun `test go to super`() {
        myFixture.configureByText("lib.rt", traits)
        assertEquals("area of Area", superAt("area(&self) -> u8 { 1 }"))
        assertEquals("area of Area", superAt("{ 3 }"))
        assertEquals("double of Area", superAt("double(&self) -> u8 { 6 }"))
        assertEquals("SIDES of Area", superAt("SIDES: u8 = 4"))
        assertEquals("Unit of Area", superAt("Unit = u8"))
        assertEquals("Area", (RattleGotoSuperHandler.target(myFixture.file, myFixture.file.text.indexOf("impl Area for Square")) as RtNamedElement).name)
        assertNull(superAt("area_of"))
        assertNull(superAt("struct Square"))
        assertNull(superAt("fn area(&self) -> u8;"))
    }

    fun `test the gutter's arrows`() {
        myFixture.configureByText("lib.rt", traits)
        val text = myFixture.file.text
        val found = myFixture.findAllGutters().map {
            val info = (it as com.intellij.codeInsight.daemon.LineMarkerInfo.LineMarkerGutterIconRenderer<*>).lineMarkerInfo
            val line = text.substring(0, info.startOffset).count { c -> c == '\n' } + 1
            "$line ${text.substring(info.startOffset, info.endOffset)}: ${it.tooltipText}"
        }.sorted()
        assertEquals(
            listOf(
                "1 Area: Has impls",
                "11 SIDES: Implements a member of 'Area'",
                "12 Unit: Implements a member of 'Area'",
                "13 area: Implements a member of 'Area'",
                "16 SIDES: Implements a member of 'Area'",
                "17 Unit: Implements a member of 'Area'",
                "18 area: Implements a member of 'Area'",
                "19 double: Implements a member of 'Area'",
                "2 SIDES: Is implemented",
                "3 Unit: Is implemented",
                "4 area: Is implemented",
                "5 double: Is implemented",
            ),
            found,
        )
    }
}
