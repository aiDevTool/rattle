package ai.dev.tools.rattle.resolve

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RtRenameTest : BasePlatformTestCase() {
    private fun rename(before: String, newName: String, after: String) {
        myFixture.configureByText("lib.rt", before.trimIndent())
        myFixture.renameElementAtCaret(newName)
        myFixture.checkResult(after.trimIndent())
    }

    fun `test a variable`() = rename(
        """
        fn main() {
            let x<caret> = 1;
            let y = x + x;
        }
        """,
        "count",
        """
        fn main() {
            let count = 1;
            let y = count + count;
        }
        """,
    )

    fun `test a variable from its usage`() = rename(
        """
        fn main() {
            let x = 1;
            let y = <caret>x + x;
        }
        """,
        "count",
        """
        fn main() {
            let count = 1;
            let y = count + count;
        }
        """,
    )

    fun `test a shadowed variable keeps its name`() = rename(
        """
        fn main() {
            let x = 1;
            let x<caret> = x + 1;
            x;
        }
        """,
        "y",
        """
        fn main() {
            let x = 1;
            let y = x + 1;
            y;
        }
        """,
    )

    fun `test a parameter`() = rename(
        """
        fn double(n<caret>: u8) -> u8 { n * 2 }
        fn other(n: u8) -> u8 { n }
        """,
        "value",
        """
        fn double(value: u8) -> u8 { value * 2 }
        fn other(n: u8) -> u8 { n }
        """,
    )

    fun `test a variable in a macro's arguments`() = rename(
        """
        fn main() {
            let x<caret> = 1;
            assert!(x > 0);
        }
        """,
        "count",
        """
        fn main() {
            let count = 1;
            assert!(count > 0);
        }
        """,
    )

    fun `test a parameter in clauses`() = rename(
        """
        fn push(items<caret>: &mut Vec<u8>, value: u8)
            requires { length items.old < 9 }
            ensures { items.new ≡ items.old ++ [ value ] × specs.items value }
        { items.push(value) }
        """,
        "all",
        """
        fn push(all: &mut Vec<u8>, value: u8)
            requires { length all.old < 9 }
            ensures { all.new ≡ all.old ++ [ value ] × specs.items value }
        { all.push(value) }
        """,
    )

    fun `test a parameter to a word that AnTT reserves`() = rename(
        """
        fn f(bytes<caret>: u8) -> u8
            requires { bytes < 9 }
        { bytes }
        """,
        "data",
        """
        fn f(data: u8) -> u8
            requires { «data» < 9 }
        { data }
        """,
    )

    fun `test a parameter that a clause's lambda hides`() = rename(
        """
        fn f(it<caret>: u8) -> u8
            ensures { specs.all (λ it. it < 9) }
        { it }
        """,
        "value",
        """
        fn f(value: u8) -> u8
            ensures { specs.all (λ it. it < 9) }
        { value }
        """,
    )

    fun `test a ghost parameter`() = rename(
        """
        fn below(n: u8) -> u8
            ghost limit<caret>: { ℕ }
            requires { n < limit }
            ensures { result < limit }
        { n }
        """,
        "most",
        """
        fn below(n: u8) -> u8
            ghost most: { ℕ }
            requires { n < most }
            ensures { result < most }
        { n }
        """,
    )

    fun `test a field in an invariant`() = rename(
        """
        struct Even { n<caret>: u8, ghost even: { n % 2 ≡ 0 × n < 9 } }
        fn f(e: &Even) -> u8 { e.n }
        """,
        "value",
        """
        struct Even { value: u8, ghost even: { value % 2 ≡ 0 × value < 9 } }
        fn f(e: &Even) -> u8 { e.value }
        """,
    )

    fun `test a function`() = rename(
        """
        fn helper<caret>() {}
        mod a { fn f() { super::helper(); crate::helper(); } }
        fn main() { helper(); }
        """,
        "assist",
        """
        fn assist() {}
        mod a { fn f() { super::assist(); crate::assist(); } }
        fn main() { assist(); }
        """,
    )

    fun `test a function to a keyword`() = rename(
        """
        fn helper<caret>() {}
        fn main() { helper(); }
        """,
        "type",
        """
        fn r#type() {}
        fn main() { r#type(); }
        """,
    )

    fun `test a struct`() = rename(
        """
        struct Point<caret> { x: u8 }
        impl Point { fn new() -> Self { Point { x: 0 } } }
        fn f(p: &Point) -> Point { Point::new() }
        """,
        "Place",
        """
        struct Place { x: u8 }
        impl Place { fn new() -> Self { Place { x: 0 } } }
        fn f(p: &Place) -> Place { Place::new() }
        """,
    )

    fun `test an import follows`() = rename(
        """
        mod shapes { pub struct Circle<caret>; }
        use shapes::Circle;
        use shapes::{Circle as Round};
        fn f(c: Circle, r: Round) {}
        """,
        "Disc",
        """
        mod shapes { pub struct Disc; }
        use shapes::Disc;
        use shapes::{Disc as Round};
        fn f(c: Disc, r: Round) {}
        """,
    )

    fun `test a variant`() = rename(
        """
        enum Light { On<caret>, Off }
        use Light::*;
        fn f(l: Light) -> Light {
            match l { On => Light::Off, Off => Light::On }
        }
        """,
        "Lit",
        """
        enum Light { Lit, Off }
        use Light::*;
        fn f(l: Light) -> Light {
            match l { Lit => Light::Off, Off => Light::Lit }
        }
        """,
    )

    fun `test a field`() = rename(
        """
        struct Point { x<caret>: u8, y: u8 }
        fn f(p: &Point) -> u8 {
            let q = Point { x: 1, y: 2 };
            let Point { x: a, y: b } = q;
            p.x + a
        }
        """,
        "left",
        """
        struct Point { left: u8, y: u8 }
        fn f(p: &Point) -> u8 {
            let q = Point { left: 1, y: 2 };
            let Point { left: a, y: b } = q;
            p.left + a
        }
        """,
    )

    fun `test a field with a shorthand keeps the variable`() = rename(
        """
        struct Point { x<caret>: u8, y: u8 }
        fn f(x: u8, p: Point) -> Point {
            let Point { x, y } = p;
            Point { x, y }
        }
        """,
        "left",
        """
        struct Point { left: u8, y: u8 }
        fn f(x: u8, p: Point) -> Point {
            let Point { left: x, y } = p;
            Point { left: x, y }
        }
        """,
    )

    fun `test a variable of a shorthand keeps the field`() = rename(
        """
        struct Point { x: u8, y: u8 }
        fn f(p: Point) -> Point {
            let Point { x<caret>, y } = p;
            Point { x, y }
        }
        """,
        "left",
        """
        struct Point { x: u8, y: u8 }
        fn f(p: Point) -> Point {
            let Point { x: left, y } = p;
            Point { x: left, y }
        }
        """,
    )

    fun `test a parameter in a shorthand keeps the field`() = rename(
        """
        struct Point { x: u8 }
        fn f(x<caret>: u8) -> Point { Point { x } }
        """,
        "left",
        """
        struct Point { x: u8 }
        fn f(left: u8) -> Point { Point { x: left } }
        """,
    )

    fun `test a method`() = rename(
        """
        struct Counter { n: u8 }
        impl Counter {
            fn get<caret>(&self) -> u8 { self.n }
            fn twice(&self) -> u8 { self.get() + Self::get(self) + Counter::get(self) }
        }
        """,
        "value",
        """
        struct Counter { n: u8 }
        impl Counter {
            fn value(&self) -> u8 { self.n }
            fn twice(&self) -> u8 { self.value() + Self::value(self) + Counter::value(self) }
        }
        """,
    )

    fun `test a type parameter`() = rename(
        """
        fn first<T<caret>: Copy>(items: &[T]) -> T where T: Clone { let x: T = items[0]; x }
        struct T;
        """,
        "Item",
        """
        fn first<Item: Copy>(items: &[Item]) -> Item where Item: Clone { let x: Item = items[0]; x }
        struct T;
        """,
    )

    fun `test a lifetime`() = rename(
        """
        fn longest<'a<caret>, 'b: 'a>(x: &'a str, y: &'b str) -> &'a str { x }
        """,
        "'long",
        """
        fn longest<'long, 'b: 'long>(x: &'long str, y: &'b str) -> &'long str { x }
        """,
    )

    fun `test a lifetime with no quote`() = rename(
        """
        struct View<'a<caret>> { text: &'a str }
        """,
        "text",
        """
        struct View<'text> { text: &'text str }
        """,
    )

    fun `test a label`() = rename(
        """
        fn main() {
            'outer<caret>: loop {
                loop { break 'outer; }
                continue 'outer;
            }
        }
        """,
        "'rows",
        """
        fn main() {
            'rows: loop {
                loop { break 'rows; }
                continue 'rows;
            }
        }
        """,
    )

    fun `test a module`() = rename(
        """
        mod shapes<caret> { pub struct Circle; }
        use shapes::Circle;
        fn f(c: shapes::Circle, d: crate::shapes::Circle) {}
        """,
        "forms",
        """
        mod forms { pub struct Circle; }
        use forms::Circle;
        fn f(c: forms::Circle, d: crate::forms::Circle) {}
        """,
    )

    fun `test a macro`() = rename(
        """
        macro_rules! make<caret> { () => {}; }
        make! {}
        fn f() { make!(); }
        """,
        "build",
        """
        macro_rules! build { () => {}; }
        build! {}
        fn f() { build!(); }
        """,
    )

    fun `test a constant in a pattern`() = rename(
        """
        const LIMIT<caret>: u8 = 9;
        fn f(n: u8) -> u8 { match n { LIMIT => LIMIT, other => other } }
        """,
        "MOST",
        """
        const MOST: u8 = 9;
        fn f(n: u8) -> u8 { match n { MOST => MOST, other => other } }
        """,
    )

    fun `test Self stays`() = rename(
        """
        struct Stack<caret>;
        impl Stack { fn new() -> Self { Self } }
        """,
        "Pile",
        """
        struct Pile;
        impl Pile { fn new() -> Self { Self } }
        """,
    )

    fun `test across files`() {
        myFixture.addFileToProject("src/shapes.rt", "pub fn area() {}\nfn again() { area(); }")
        myFixture.addFileToProject("src/other.rt", "fn f() { crate::shapes::area(); super::shapes::area(); }")
        val root = myFixture.addFileToProject("src/lib.rt", "mod shapes;\nmod other;\nfn f() { shapes::ar<caret>ea(); }")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        myFixture.renameElementAtCaret("size")
        myFixture.checkResult("mod shapes;\nmod other;\nfn f() { shapes::size(); }")
        myFixture.checkResult("src/shapes.rt", "pub fn size() {}\nfn again() { size(); }", false)
        myFixture.checkResult("src/other.rt", "fn f() { crate::shapes::size(); super::shapes::size(); }", false)
    }

    fun `test names that can be written`() {
        val validator = RattleNamesValidator()
        for (name in listOf("x", "snake_case", "Type9", "_x", "'a", "type", "match", "spec", "pin")) {
            assertTrue(name, validator.isIdentifier(name, project) && !validator.isKeyword(name, project))
        }
        for (name in listOf("", "9x", "a b", "a-b", "a::b", "x!", "'", "\"x\"")) {
            assertFalse(name, validator.isIdentifier(name, project))
        }
        for (name in listOf("self", "Self", "crate", "super", "_", "requires", "ensures", "ghost", "yield", "abstract")) {
            assertTrue(name, validator.isKeyword(name, project) || !validator.isIdentifier(name, project))
        }
    }

    /** A file's text as the editor has it, saved or not. */
    private fun text(path: String): String =
        com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(myFixture.findFileInTempDir(path))!!.text

    fun `test a module's line renames its file`() {
        myFixture.addFileToProject("src/shapes.rt", "pub struct Circle;")
        myFixture.addFileToProject("src/other.rt", "use crate::shapes::Circle;")
        val root = myFixture.addFileToProject("src/lib.rt", "mod sha<caret>pes;\nmod other;\nfn f(c: shapes::Circle) {}")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        myFixture.renameElementAtCaret("figures")
        myFixture.checkResult("mod figures;\nmod other;\nfn f(c: figures::Circle) {}")
        assertNull(myFixture.tempDirFixture.getFile("src/shapes.rt"))
        assertEquals("pub struct Circle;", text("src/figures.rt"))
        assertEquals("use crate::figures::Circle;", text("src/other.rt"))
    }

    fun `test a module's line renames its folder`() {
        myFixture.addFileToProject("src/shapes/mod.rt", "pub mod round;")
        myFixture.addFileToProject("src/shapes/round.rt", "pub struct Circle;")
        val root = myFixture.addFileToProject("src/lib.rt", "mod sha<caret>pes;\nfn f(c: shapes::round::Circle) {}")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        myFixture.renameElementAtCaret("figures")
        myFixture.checkResult("mod figures;\nfn f(c: figures::round::Circle) {}")
        assertNull(myFixture.tempDirFixture.getFile("src/shapes/mod.rt"))
        assertEquals("pub mod round;", text("src/figures/mod.rt"))
        assertEquals("pub struct Circle;", text("src/figures/round.rt"))
    }

    fun `test a module's file renames its line`() {
        val shapes = myFixture.addFileToProject("src/shapes.rt", "pub struct Circle;")
        myFixture.addFileToProject("src/other.rt", "use crate::shapes::Circle;")
        myFixture.addFileToProject("src/lib.rt", "mod shapes;\nmod other;\nfn f(c: shapes::Circle) {}")
        myFixture.renameElement(shapes, "figures.rt")
        assertEquals("mod figures;\nmod other;\nfn f(c: figures::Circle) {}", text("src/lib.rt"))
        assertEquals("use crate::figures::Circle;", text("src/other.rt"))
    }

    fun `test a module with a path keeps its file`() {
        myFixture.addFileToProject("src/impl/shapes_v2.rt", "pub struct Circle;")
        val root = myFixture.addFileToProject("src/lib.rt", "#[path = \"impl/shapes_v2.rt\"]\nmod sha<caret>pes;\nfn f(c: shapes::Circle) {}")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        myFixture.renameElementAtCaret("figures")
        myFixture.checkResult("#[path = \"impl/shapes_v2.rt\"]\nmod figures;\nfn f(c: figures::Circle) {}")
        assertNotNull(myFixture.tempDirFixture.getFile("src/impl/shapes_v2.rt"))
    }

    fun `test an inline module renames no file`() {
        myFixture.addFileToProject("src/shapes.rt", "pub struct Square;")
        val root = myFixture.addFileToProject("src/lib.rt", "mod sha<caret>pes { pub struct Circle; }\nfn f(c: shapes::Circle) {}")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        myFixture.renameElementAtCaret("figures")
        myFixture.checkResult("mod figures { pub struct Circle; }\nfn f(c: figures::Circle) {}")
        assertNotNull(myFixture.tempDirFixture.getFile("src/shapes.rt"))
    }
}
