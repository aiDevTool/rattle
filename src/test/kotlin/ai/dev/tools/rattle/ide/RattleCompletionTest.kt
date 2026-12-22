package ai.dev.tools.rattle.ide

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RattleCompletionTest : BasePlatformTestCase() {
    private var autocomplete = true

    override fun setUp() {
        super.setUp()
        // A lone variant is shown too, and not written at once.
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

    private fun variants(text: String, file: String = "lib.rt"): List<String> {
        myFixture.configureByText(file, text.trimIndent())
        return myFixture.completeBasic().orEmpty().map { it.lookupString }
    }

    private fun has(text: String, vararg names: String) {
        val found = variants(text)
        for (name in names) assertTrue("'$name' is missing among $found", name in found)
    }

    private fun hasNot(text: String, vararg names: String) {
        val found = variants(text)
        for (name in names) assertFalse("'$name' should not be among $found", name in found)
    }

    /** Chooses [name] of the list, and compares the text. */
    private fun choose(before: String, name: String, after: String) {
        myFixture.configureByText("lib.rt", before.trimIndent())
        val elements = myFixture.completeBasic().orEmpty()
        val element = elements.firstOrNull { it.lookupString == name } ?: error("no '$name' among ${elements.map { it.lookupString }}")
        myFixture.lookup.currentItem = element
        myFixture.finishLookup('\n')
        myFixture.checkResult(after.trimIndent())
    }

    // Names in scope

    fun `test variables and parameters`() = has(
        """
        fn f(count: u8) {
            let total = 1;
            <caret>
            let later = 2;
        }
        """,
        "count", "total", "f",
    )

    fun `test a variable below is not offered`() = hasNot(
        """
        fn f(count: u8) {
            <caret>
            let later = 2;
        }
        """,
        "later",
    )

    fun `test a prefix narrows`() {
        val found = variants(
            """
            fn total_of() {}
            fn other() {}
            fn f() { let total = 1; tot<caret> }
            """,
        )
        assertEquals(listOf("total", "total_of"), found.sorted())
    }

    fun `test items of the module`() = has(
        """
        struct Point;
        enum Light { On }
        const LIMIT: u8 = 1;
        mod inner {}
        fn f() { <caret> }
        """,
        "Point", "Light", "LIMIT", "inner", "f",
    )

    fun `test imports`() = has(
        """
        mod shapes { pub struct Circle; pub fn area() {} pub struct Hidden; }
        use shapes::{Circle, area as size};
        fn f() { <caret> }
        """,
        "Circle", "size", "shapes",
    )

    fun `test a type's place offers types only`() {
        val found = variants(
            """
            struct Point;
            trait Shape {}
            fn helper() {}
            const LIMIT: u8 = 1;
            fn f<T>(p: <caret>) {}
            """,
        )
        assertTrue(found.containsAll(listOf("Point", "Shape", "T", "u8", "usize", "bool", "Self")))
        assertFalse("helper" in found)
        assertFalse("LIMIT" in found)
        assertFalse("if" in found)
    }

    fun `test keywords of an expression`() = has(
        """
        fn f() { let x = <caret>; }
        """,
        "if", "match", "loop", "true", "false", "self", "crate", "unsafe",
    )

    fun `test let only where a statement starts`() {
        assertTrue("let" in variants("fn f() { <caret> }"))
        assertFalse("let" in variants("fn f() { let x = <caret>; }"))
        assertFalse("fn" in variants("fn f() { let x = 1 + <caret>; }"))
    }

    fun `test keywords of items`() {
        val found = variants("<caret>")
        assertTrue(found.toString(), found.containsAll(listOf("fn", "struct", "enum", "trait", "impl", "mod", "use", "pub", "ghost")))
        assertFalse("let" in found)
        assertFalse("requires" in found)
    }

    fun `test keywords of members`() = has(
        """
        struct S;
        impl S { <caret> }
        """,
        "fn", "const", "type", "pub", "ghost",
    )

    fun `test clauses after a signature`() = has(
        """
        fn max(x: u8, y: u8) -> u8
            <caret>
        """,
        "requires", "ensures", "total_if", "panics_only_if", "spec", "where",
    )

    fun `test no clause after a finished function`() = hasNot(
        """
        fn max(x: u8, y: u8) -> u8 { x }
        <caret>
        """,
        "requires", "ensures",
    )

    // Paths

    fun `test after a module`() {
        val found = variants(
            """
            mod shapes { pub struct Circle; pub fn area() {} pub mod round {} }
            fn outside() {}
            fn f() { shapes::<caret> }
            """,
        )
        assertEquals(listOf("Circle", "area", "round"), found.sorted())
    }

    fun `test after an enum`() {
        val found = variants(
            """
            enum Light { On, Off }
            impl Light { fn dark() -> Light { Light::Off } const N: u8 = 2; }
            fn f() { Light::<caret> }
            """,
        )
        assertEquals(listOf("N", "Off", "On", "dark"), found.sorted())
    }

    fun `test after a struct`() {
        val found = variants(
            """
            struct Stack { n: u8 }
            impl Stack { fn new() -> Stack { todo!() } fn len(&self) -> u8 { 0 } }
            trait Named { fn name() -> u8 { 0 } }
            impl Named for Stack {}
            fn f() { Stack::<caret> }
            """,
        )
        assertEquals(listOf("len", "name", "new"), found.sorted())
    }

    fun `test after Self`() = has(
        """
        struct Stack;
        impl Stack {
            const MAX: u8 = 1;
            fn new() -> Self { todo!() }
            fn again() -> Self { Self::<caret> }
        }
        """,
        "new", "again", "MAX",
    )

    fun `test after a type parameter`() = has(
        """
        trait Named { fn name() -> u8; type Item; }
        fn f<T: Named>() { T::<caret> }
        """,
        "name", "Item",
    )

    fun `test after crate`() = has(
        """
        mod a { fn f() { crate::<caret> } }
        fn top() {}
        """,
        "a", "top",
    )

    fun `test a path's type offers types only`() {
        val found = variants(
            """
            mod shapes { pub struct Circle; pub fn area() {} }
            fn f(c: shapes::<caret>) {}
            """,
        )
        assertEquals(listOf("Circle"), found)
    }

    // Imports

    fun `test an import's first name`() = has(
        """
        mod shapes { pub struct Circle; }
        use <caret>;
        """,
        "shapes", "crate", "self", "super",
    )

    fun `test an import after a module`() {
        val found = variants(
            """
            mod shapes { pub struct Circle; pub fn area() {} }
            use shapes::<caret>;
            """,
        )
        assertEquals(listOf("Circle", "area", "self"), found.sorted())
    }

    fun `test an import in a group`() {
        val found = variants(
            """
            mod shapes { pub struct Circle; pub fn area() {} }
            use shapes::{Circle, <caret>};
            """,
        )
        assertEquals(listOf("Circle", "area", "self"), found.sorted())
    }

    fun `test an import of an enum's variants`() {
        val found = variants(
            """
            enum Light { On, Off }
            impl Light { fn dark() {} }
            use Light::<caret>;
            """,
        )
        assertEquals(listOf("Off", "On"), found.sorted())
    }

    // After a dot

    fun `test fields and methods`() {
        val found = variants(
            """
            struct Point { x: u8, y: u8 }
            impl Point {
                fn new() -> Point { todo!() }
                fn len(&self) -> u8 { 0 }
                fn scale(&mut self, by: u8) {}
            }
            fn f(p: Point) { p.<caret> }
            """,
        )
        assertEquals(listOf("len", "scale", "x", "y"), found.sorted())
    }

    fun `test members of self`() = has(
        """
        struct Counter { n: u8 }
        impl Counter {
            fn get(&self) -> u8 { self.<caret> }
        }
        """,
        "n", "get",
    )

    fun `test methods of a bound`() = has(
        """
        trait Score { fn score(&self) -> u8; fn make() -> u8; }
        fn f<T: Score>(item: &T) { item.<caret> }
        """,
        "score",
    )

    fun `test a function that is no method is not offered after a dot`() = hasNot(
        """
        trait Score { fn score(&self) -> u8; fn make() -> u8; }
        fn f<T: Score>(item: &T) { item.<caret> }
        """,
        "make",
    )

    fun `test members with a prefix`() {
        val found = variants(
            """
            struct Point { x: u8, y: u8 }
            impl Point { fn xy(&self) -> u8 { 0 } }
            fn f(p: Point) { p.x<caret> }
            """,
        )
        assertEquals(listOf("x", "xy"), found.sorted())
    }

    fun `test members of what a generic call gives`() = has(
        """
        enum Option<T> { None, Some(T) }
        impl<T> Option<T> { fn unwrap(self) -> T { loop {} } }
        struct Point { x: u8 }
        impl Point { fn len(&self) -> u8 { 0 } }
        fn f(p: Option<Point>) { p.unwrap().<caret> }
        """,
        "x", "len",
    )

    fun `test members of a pattern's variable`() = has(
        """
        enum Option<T> { None, Some(T) }
        struct Point { x: u8 }
        fn f(p: Option<Point>) { if let Option::Some(inner) = p { inner.<caret> } }
        """,
        "x",
    )

    fun `test members of a closure's parameter`() = has(
        """
        trait FnOnce<A> { type Output; }
        enum Option<T> { None, Some(T) }
        impl<T> Option<T> { fn map<U, F: FnOnce(T) -> U>(self, f: F) -> Option<U> { loop {} } }
        struct Point { x: u8 }
        fn f(p: Option<Point>) { p.map(|inner| inner.<caret>); }
        """,
        "x",
    )

    fun `test a tuple's fields`() {
        assertEquals(listOf("0", "1"), variants("fn f(p: (u8, bool)) { p.<caret> }").sorted())
        assertEquals(listOf("0", "1"), variants("struct Pair(u8, bool);\nfn f(p: &Pair) { p.<caret> }").sorted())
    }

    fun `test members through a dereference`() = has(
        """
        trait Deref { type Target; fn deref(&self) -> &Self::Target; }
        struct Inner { x: u8 }
        impl Inner { fn size(&self) -> u8 { 1 } }
        struct Outer;
        impl Deref for Outer { type Target = Inner; fn deref(&self) -> &Inner { loop {} } }
        fn f(o: Outer) { o.<caret> }
        """,
        "x", "size", "deref",
    )

    fun `test a member's type is the one for this value`() {
        myFixture.configureByText(
            "lib.rt",
            """
            struct Wrap<T> { value: T }
            impl<T> Wrap<T> { fn get(&self) -> &T { &self.value } }
            fn f(w: Wrap<u8>) { w.<caret> }
            """.trimIndent(),
        )
        val shown = myFixture.completeBasic().orEmpty().associate { element ->
            val presentation = com.intellij.codeInsight.lookup.LookupElementPresentation()
            element.renderElement(presentation)
            element.lookupString to presentation.typeText
        }
        assertEquals(mapOf("value" to "u8", "get" to "&u8"), shown)
    }

    fun `test nothing after a dot of an unknown type`() {
        assertEmpty(variants("fn f() { make().<caret> }"))
    }

    // Structs

    fun `test a literal's fields`() {
        val found = variants(
            """
            struct Point { x: u8, y: u8, z: u8 }
            fn f(y: u8) -> Point { Point { x: 1, <caret> } }
            """,
        )
        assertTrue(found.toString(), found.containsAll(listOf("y", "z")))
        assertFalse("x" in found.take(2))
        assertEquals(listOf("y", "z"), found.take(2).sorted())
    }

    fun `test a pattern's fields`() {
        val found = variants(
            """
            struct Point { x: u8, y: u8, z: u8 }
            fn f(p: Point) { let Point { x, <caret> } = p; }
            """,
        )
        assertEquals(listOf("y", "z"), found.sorted())
    }

    fun `test a variant's fields`() = has(
        """
        enum Shape { Rect { w: u8, h: u8 } }
        fn f() -> Shape { Shape::Rect { <caret> } }
        """,
        "w", "h",
    )

    // Patterns

    fun `test variants in a pattern`() {
        val found = variants(
            """
            enum Light { On, Off }
            use Light::*;
            const LIMIT: u8 = 1;
            fn helper() {}
            fn f(l: Light) { match l { <caret> } }
            """,
        )
        assertTrue(found.toString(), found.containsAll(listOf("On", "Off", "Light", "LIMIT", "mut", "ref")))
        assertFalse("helper" in found)
    }

    // Attributes and macros

    fun `test attributes`() = has(
        """
        #[<caret>]
        fn f() {}
        """,
        "total", "never_panics", "unconfined", "partial", "derive", "test",
    )

    fun `test derives`() {
        val found = variants(
            """
            #[derive(<caret>)]
            struct S;
            """,
        )
        assertTrue(found.toString(), found.containsAll(listOf("Drop", "Clone", "Debug")))
    }

    fun `test a macro`() = has(
        """
        macro_rules! square { () => {}; }
        fn f() { squ<caret> }
        """,
        "square",
    )

    // What choosing writes

    fun `test a function gets its parentheses`() = choose(
        """
        fn total_of(n: u8) -> u8 { n }
        fn f() { tot<caret> }
        """,
        "total_of",
        """
        fn total_of(n: u8) -> u8 { n }
        fn f() { total_of(<caret>) }
        """,
    )

    fun `test a function with no parameter`() = choose(
        """
        fn total_of() -> u8 { 0 }
        fn f() { tot<caret> }
        """,
        "total_of",
        """
        fn total_of() -> u8 { 0 }
        fn f() { total_of()<caret> }
        """,
    )

    fun `test parentheses that are there stay`() = choose(
        """
        fn total_of(n: u8) -> u8 { n }
        fn f() { tot<caret>(1) }
        """,
        "total_of",
        """
        fn total_of(n: u8) -> u8 { n }
        fn f() { total_of<caret>(1) }
        """,
    )

    fun `test a function in an import gets none`() = choose(
        """
        mod a { pub fn total_of() {} }
        use a::tot<caret>;
        """,
        "total_of",
        """
        mod a { pub fn total_of() {} }
        use a::total_of<caret>;
        """,
    )

    fun `test a method gets its parentheses`() = choose(
        """
        struct Point { x: u8 }
        impl Point { fn scale(&mut self, by: u8) {} }
        fn f(mut p: Point) { p.sc<caret> }
        """,
        "scale",
        """
        struct Point { x: u8 }
        impl Point { fn scale(&mut self, by: u8) {} }
        fn f(mut p: Point) { p.scale(<caret>) }
        """,
    )

    fun `test a macro gets its mark`() = choose(
        """
        macro_rules! square { () => {}; }
        fn f() { squ<caret> }
        """,
        "square",
        """
        macro_rules! square { () => {}; }
        fn f() { square!(<caret>) }
        """,
    )

    fun `test a literal's field gets its colon`() = choose(
        """
        struct Point { left: u8 }
        fn f() -> Point { Point { le<caret> } }
        """,
        "left",
        """
        struct Point { left: u8 }
        fn f() -> Point { Point { left: <caret> } }
        """,
    )

    fun `test a keyword gets a space`() = choose(
        """
        fn f() { mat<caret> }
        """,
        "match",
        """
        fn f() { match <caret> }
        """,
    )

    fun `test a clause gets its braces`() = choose(
        """
        fn f(x: u8)
            req<caret>
        """,
        "requires",
        """
        fn f(x: u8)
            requires {  }<caret>
        """,
    )

    // Other crates

    fun `test crates and their items`() {
        myFixture.addFileToProject("shapes/BUILD.bazel", "rattle_library(name = \"shapes\")")
        myFixture.addFileToProject("shapes/src/lib.rt", "pub struct Circle;\npub fn area() {}")
        myFixture.addFileToProject("app/BUILD.bazel", "rattle_binary(name = \"app\", deps = [\"//shapes\"])")
        val main = myFixture.addFileToProject("app/src/main.rt", "fn main() { sha<caret> }")
        myFixture.configureFromExistingVirtualFile(main.virtualFile)
        assertTrue("shapes" in myFixture.completeBasic().orEmpty().map { it.lookupString })
        myFixture.type("pes::")
        assertEquals(listOf("Circle", "area"), myFixture.completeBasic().orEmpty().map { it.lookupString }.sorted())
    }

    fun `test the prelude`() {
        myFixture.addFileToProject("library/core/BUILD.bazel", "rattle_library(name = \"core\")")
        myFixture.addFileToProject("library/core/src/lib.rt", "pub mod prelude;\npub mod option;")
        myFixture.addFileToProject("library/core/src/prelude.rt", "pub use crate::option::Option::{self, None, Some};")
        myFixture.addFileToProject("library/core/src/option.rt", "pub enum Option<T> { None, Some(T) }")
        val main = myFixture.addFileToProject("app/src/main.rt", "fn main(x: Option<u8>) { match x { <caret> } }")
        myFixture.configureFromExistingVirtualFile(main.virtualFile)
        val inPattern = myFixture.completeBasic().orEmpty().map { it.lookupString }
        assertTrue(inPattern.toString(), inPattern.containsAll(listOf("Some", "None", "Option")))
        val other = myFixture.addFileToProject("app/src/other.rt", "fn f() -> <caret> {}")
        myFixture.configureFromExistingVirtualFile(other.virtualFile)
        val inType = myFixture.completeBasic().orEmpty().map { it.lookupString }
        assertTrue(inType.toString(), "Option" in inType)
        assertFalse("Some" in inType)
    }
}
