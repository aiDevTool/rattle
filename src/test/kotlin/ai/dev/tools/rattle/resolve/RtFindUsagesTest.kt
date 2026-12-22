package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.testutil.Marked
import ai.dev.tools.rattle.testutil.lexemes
import com.intellij.lang.cacheBuilder.WordOccurrence
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RtFindUsagesTest : BasePlatformTestCase() {
    /** The usages of the `⟪declaration⟫` have to be just the `⟦names⟧`. */
    private fun check(vararg files: Pair<String, String>) {
        val marked = Marked(files.toList())
        val psi = marked.texts.associate { (path, text) -> path to myFixture.addFileToProject(path, text) }
        val declared = marked.declarations.single()
        val leaf = psi.getValue(declared.path).findElementAt(declared.offset)!!
        val element = PsiTreeUtil.getParentOfType(leaf, PsiNameIdentifierOwner::class.java)!!
        assertEquals(declared.offset, element.nameIdentifier!!.textOffset)
        val found = myFixture.findUsages(element).map {
            Marked.Place(it.virtualFile!!.path.removePrefix("/src/"), it.navigationRange!!.startOffset)
        }
        assertEquals(marked.references.sortedBy { it.toString() }, found.sortedBy { it.toString() })
    }

    private fun check(text: String) = check("lib.rt" to text.trimIndent())

    fun `test a variable`() = check(
        """
        fn main() {
            let ⟪x⟫ = 1;
            let y = ⟦x⟧ + ⟦x⟧;
            { let x = 2; x; }
        }
        fn other(x: u8) -> u8 { x }
        """,
    )

    fun `test a parameter`() = check(
        """
        fn double(⟪n⟫: u8) -> u8 { let m = ⟦n⟧; ⟦n⟧ * m }
        fn other(n: u8) -> u8 { n }
        """,
    )

    fun `test a function`() = check(
        """
        fn ⟪helper⟫() {}
        mod a { fn f() { super::⟦helper⟧(); } fn helper() {} fn g() { helper(); } }
        fn main() { ⟦helper⟧(); let f = ⟦helper⟧; }
        """,
    )

    fun `test a struct`() = check(
        """
        struct ⟪Point⟫ { x: u8 }
        impl ⟦Point⟧ { fn new() -> ⟦Point⟧ { ⟦Point⟧ { x: 0 } } }
        fn f(p: &⟦Point⟧) { let ⟦Point⟧ { x } = p; ⟦Point⟧::new(); }
        """,
    )

    fun `test a struct through Self`() = check(
        """
        struct ⟪Point⟫;
        impl ⟦Point⟧ { fn new() -> ⟦Self⟧ { ⟦Self⟧ } }
        """,
    )

    fun `test a field`() = check(
        """
        struct Point { ⟪x⟫: u8, y: u8 }
        struct Other { x: u8 }
        fn f(p: &Point, o: &Other) -> u8 {
            let q = Point { ⟦x⟧: 1, y: 2 };
            let Point { ⟦x⟧: a, .. } = q;
            let Point { ⟦x⟧, .. } = q;
            p.⟦x⟧ + o.x
        }
        """,
    )

    fun `test a method`() = check(
        """
        struct Counter { n: u8 }
        struct Other;
        impl Other { fn get(&self) -> u8 { 0 } }
        impl Counter {
            fn ⟪get⟫(&self) -> u8 { self.n }
            fn twice(&self, o: &Other) -> u8 { self.⟦get⟧() + Self::⟦get⟧(self) + o.get() }
        }
        fn f(c: Counter) -> u8 { c.⟦get⟧() + Counter::⟦get⟧(&c) }
        """,
    )

    fun `test a variant`() = check(
        """
        enum Light { ⟪On⟫, Off }
        use Light::{⟦On⟧, Off};
        fn f(l: Light) -> Light { match l { ⟦On⟧ => Off, Light::Off => Light::⟦On⟧ } }
        """,
    )

    fun `test a type parameter`() = check(
        """
        fn first<⟪T⟫: Copy>(items: &[⟦T⟧]) -> ⟦T⟧ where ⟦T⟧: Clone { items[0] }
        fn second<T>(items: &[T]) {}
        """,
    )

    fun `test a lifetime`() = check(
        """
        fn longest<⟪'a⟫, 'b: ⟦'a⟧>(x: &⟦'a⟧ str, y: &'b str) -> &⟦'a⟧ str { x }
        fn other<'a>(x: &'a str) {}
        """,
    )

    fun `test a label`() = check(
        """
        fn main() {
            ⟪'outer⟫: loop { loop { break ⟦'outer⟧; } continue ⟦'outer⟧; }
            'outer: loop { break 'outer; }
        }
        """,
    )

    fun `test a macro`() = check(
        """
        macro_rules! ⟪make⟫ { () => {}; }
        ⟦make⟧! {}
        fn f() { ⟦make⟧!(); let make = 1; make; }
        """,
    )

    fun `test a module`() = check(
        """
        mod ⟪shapes⟫ { pub struct Circle; }
        use ⟦shapes⟧::Circle;
        fn f(c: ⟦shapes⟧::Circle, d: crate::⟦shapes⟧::Circle) {}
        """,
    )

    fun `test a raw name`() = check(
        """
        fn ⟪r#type⟫() {}
        fn main() { ⟦r#type⟧(); }
        """,
    )

    fun `test across files`() = check(
        "src/lib.rt" to "mod shapes;\nmod other;\nfn f() { shapes::⟦area⟧(); }",
        "src/shapes.rt" to "pub fn ⟪area⟫() {}\nfn again() { ⟦area⟧(); }",
        "src/other.rt" to "use crate::shapes::⟦area⟧;\nfn area_of() { ⟦area⟧(); }",
    )

    fun `test across crates`() = check(
        "app/BUILD.bazel" to "rattle_binary(name = \"app\", deps = [\"//shapes\"])",
        "app/src/main.rt" to "use shapes::Circle;\nfn f(c: ⟦Circle⟧) {}".replace("use shapes::Circle", "use shapes::⟦Circle⟧"),
        "shapes/BUILD.bazel" to "rattle_library(name = \"shapes\")",
        "shapes/src/lib.rt" to "pub struct ⟪Circle⟫;",
    )

    fun `test the words of a file`() {
        val found = ArrayList<String>()
        RattleWordsScanner().processWords(
            "fn r#type<'a>(x: &'a str) ensures { result ≡ specs.larger x } { self.f(\"some text\"); } // a note",
        ) {
            found += "${it.kind} ${it.baseText.subSequence(it.start, it.end)}"
            true
        }
        val code = WordOccurrence.Kind.CODE
        val text = WordOccurrence.Kind.LITERALS
        val note = WordOccurrence.Kind.COMMENTS
        assertEquals(
            listOf(
                "$code fn", "$code type", "$code a", "$code x", "$code a", "$code str", "$code ensures", "$code result",
                "$code specs", "$code larger", "$code x", "$code self", "$code f", "$text some", "$text text", "$note a",
                "$note note",
            ),
            found,
        )
    }

    fun `test what a usage is called`() {
        val file = myFixture.configureByText(
            "lib.rt",
            "struct Point { x: u8 }\nfn area(p: Point) {}\nimpl Point { fn get(&self) { let v = 1; } }\nenum E { A }\nmod m {}",
        )
        val provider = RattleFindUsagesProvider()
        val named = PsiTreeUtil.collectElementsOfType(file, RtNamedElement::class.java)
        assertEquals(
            listOf(
                "struct Point", "field x", "function area", "parameter p", "method get", "variable v", "enum E", "variant A",
                "module m",
            ),
            named.map { "${provider.getType(it)} ${provider.getDescriptiveName(it)}" },
        )
        assertTrue(named.all { provider.canFindUsagesFor(it) })
        assertEquals("area(p: Point)", provider.getNodeText(named.first { it.name == "area" }, true))
    }
}
