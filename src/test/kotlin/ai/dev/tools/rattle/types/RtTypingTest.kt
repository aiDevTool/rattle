package ai.dev.tools.rattle.types

import ai.dev.tools.rattle.psi.RtBindingPat
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** The types that the plugin finds for variables, written as the code would write them. */
class RtTypingTest : BasePlatformTestCase() {
    /** The type of the variable `it` in [text]. */
    private fun type(text: String, name: String = "it"): String {
        val file = myFixture.configureByText("lib.rt", text.trimIndent())
        val binding = PsiTreeUtil.collectElementsOfType(file, RtBindingPat::class.java).firstOrNull { it.name == name }
            ?: error("no variable '$name'")
        return RtTyping.typeOfBinding(binding).render()
    }

    private fun check(expected: String, text: String) = assertEquals(expected, type(text))

    private val option = """
        trait FnOnce<A> { type Output; }
        trait Fn<A> { type Output; }
        enum Option<T> { None, Some(T) }
        use Option::{None, Some};
        impl<T> Option<T> {
            fn unwrap(self) -> T { loop {} }
            fn map<U, F: FnOnce(T) -> U>(self, f: F) -> Option<U> { loop {} }
            fn as_ref(&self) -> Option<&T> { loop {} }
        }
    """.trimIndent()

    // Literals and operators

    fun `test literals`() {
        check("u8", "fn f() { let it = 1u8; }")
        check("{integer}", "fn f() { let it = 1; }")
        check("f32", "fn f() { let it = 1.5f32; }")
        check("{float}", "fn f() { let it = 1.5; }")
        check("bool", "fn f() { let it = true; }")
        check("char", "fn f() { let it = 'a'; }")
        check("&str", "fn f() { let it = \"a\"; }")
        check("()", "fn f() { let it = (); }")
        check("(u8, bool)", "fn f() { let it = (1u8, false); }")
        check("[u8; 2]", "fn f() { let it = [1u8, 2]; }")
        check("[bool; 4]", "fn f() { let it = [true; 4]; }")
    }

    fun `test operators`() {
        check("bool", "fn f(a: u8) { let it = a < 2; }")
        check("u8", "fn f(a: u8) { let it = a + 2; }")
        check("u16", "fn f(a: u16) { let it = 2 * a; }")
        check("bool", "fn f(a: bool) { let it = !a; }")
        check("u32", "fn f(a: u8) { let it = a as u32; }")
        check("&u8", "fn f(a: u8) { let it = &a; }")
        check("&mut u8", "fn f(mut a: u8) { let it = &mut a; }")
        check("u8", "fn f(a: &u8) { let it = *a; }")
    }

    fun `test an operator of a type is its impl's`() {
        check(
            "Meters",
            """
            trait Add<R> { type Output; fn add(self, other: R) -> Self::Output; }
            struct Meters(u32);
            impl Add<Meters> for Meters { type Output = Meters; fn add(self, other: Meters) -> Meters { self } }
            fn f(a: Meters, b: Meters) { let it = a + b; }
            """,
        )
    }

    // Blocks

    fun `test blocks and branches`() {
        check("u8", "fn f() { let it = { 1u8 }; }")
        check("()", "fn f() { let it = { 1u8; }; }")
        check("u8", "fn f(c: bool) { let it = if c { 1u8 } else { 2 }; }")
        check("()", "fn f(c: bool) { let it = if c { g(); }; }")
        check("u8", "fn f(c: bool) { let it = if c { return } else { 2u8 }; }")
        check("char", "fn f(c: bool) { let it = match c { true => panic!(), false => 'a' }; }")
        check("u8", "fn f(c: bool) { let it = unsafe { 1u8 }; }")
    }

    // Declarations

    fun `test a written type`() {
        check("u8", "fn f(it: u8) {}")
        check("&mut [u8]", "fn f(it: &mut [u8]) {}")
        check("u64", "fn f() { let it: u64 = 1; }")
        check("*const u8", "fn f(it: *const u8) {}")
        check("fn(u8) -> bool", "fn f(it: fn(u8) -> bool) {}")
        check("&pin mut S", "struct S; fn f(it: &pin mut S) {}")
        check("u8", "const LIMIT: u8 = 1; fn f() { let it = LIMIT; }")
        check("u8", "type Byte = u8; fn f(a: Byte) { let it = a; }")
    }

    fun `test a struct and its fields`() {
        check("Point", "struct Point { x: u8 } fn f() { let it = Point { x: 1 }; }")
        check("u8", "struct Point { x: u8 } fn f(p: Point) { let it = p.x; }")
        check("u8", "struct Point { x: u8 } fn f(p: &&Point) { let it = p.x; }")
        check("bool", "struct Pair(u8, bool); fn f(p: Pair) { let it = p.1; }")
        check("Pair", "struct Pair(u8, bool); fn f() { let it = Pair(1, true); }")
        check("char", "fn f(p: (u8, char)) { let it = p.1; }")
    }

    fun `test self`() {
        check("&Point", "struct Point { x: u8 } impl Point { fn f(&self) { let it = self; } }")
        check("Point", "struct Point { x: u8 } impl Point { fn f(self) { let it = self; } }")
        check("u8", "struct Point { x: u8 } impl Point { fn f(&mut self) { let it = self.x; } }")
        check("Point", "struct Point { x: u8 } impl Point { fn new() -> Self { loop {} } fn f() { let it = Self::new(); } }")
        check("&Self", "trait Shape { fn f(&self) { let it = self; } }")
    }

    // Generics

    fun `test a generic struct's fields take its arguments`() {
        check("u8", "struct Wrap<T> { value: T } fn f(w: Wrap<u8>) { let it = w.value; }")
        check("Wrap<bool>", "struct Wrap<T> { value: T } fn f() { let it = Wrap { value: true }; }")
        check("Wrap<char>", "struct Wrap<T>(T); fn f() { let it = Wrap('a'); }")
        check("T", "struct Wrap<T> { value: T } impl<T> Wrap<T> { fn f(&self) { let a = &self.value; let it = *a; } }")
    }

    fun `test a call's arguments decide its type parameters`() {
        check("u8", "fn same<T>(value: T) -> T { value } fn f() { let it = same(1u8); }")
        check("(bool, char)", "fn pair<A, B>(a: A, b: B) -> (B, A) { (b, a) } fn f() { let it = pair('a', true); }")
        check("u16", "fn make<T>() -> T { loop {} } fn f() { let it = make::<u16>(); }")
        check("_", "fn make<T>() -> T { loop {} } fn f() { let it = make(); }")
    }

    fun `test a method's result takes the receiver's arguments`() {
        check("u8", "$option\nfn f(o: Option<u8>) { let it = o.unwrap(); }")
        check("Option<&u8>", "$option\nfn f(o: Option<u8>) { let it = o.as_ref(); }")
        check("Option<char>", "$option\nfn f() { let it = Some('a'); }")
        check("Option<_>", "$option\nfn f() { let it = None; }")
        check("Option<u8>", "$option\nfn f() { let it = Option::<u8>::None; }")
    }

    fun `test an associated function's result`() {
        val stack = """
            struct Stack<T> { top: T }
            impl<T> Stack<T> {
                fn new() -> Stack<T> { loop {} }
                fn of(top: T) -> Self { Stack { top } }
            }
        """.trimIndent()
        check("Stack<_>", "$stack\nfn f() { let it = Stack::new(); }")
        check("Stack<u8>", "$stack\nfn f() { let it = Stack::<u8>::new(); }")
        check("Stack<bool>", "$stack\nfn f() { let it = Stack::of(true); }")
        check("Stack<u8>", "$stack\nfn f() { let it: Stack<u8> = Stack::new(); }")
    }

    // Closures

    fun `test a closure`() {
        check("fn(u8) -> bool", "fn f() { let it = |a: u8| a < 2; }")
        check("bool", "fn f() { let test = |a: u8| a < 2; let it = test(1); }")
        check("fn() -> u8", "fn f() { let it = || -> u8 { 1 }; }")
    }

    fun `test a closure's parameter is what the bound gives it`() {
        check("u8", "$option\nfn f(o: Option<u8>) { o.map(|it| it); }")
        check("Option<bool>", "$option\nfn f(o: Option<u8>) { let it = o.map(|n| n < 2); }")
        check("&u8", "$option\nfn each<F: Fn(&u8)>(f: F) {} fn f() { each(|it| {}); }")
        check("char", "$option\nfn each(f: impl Fn(char, u8)) {} fn f() { each(|it, _| {}); }")
    }

    // Patterns

    fun `test a pattern's parts`() {
        check("char", "fn f(p: (u8, char)) { let (_, it) = p; }")
        check("bool", "fn f(p: (u8, char, bool)) { let (.., it) = p; }")
        check("u8", "struct Point { x: u8 } fn f(p: Point) { let Point { x: it } = p; }")
        check("u8", "struct Point { it: u8 } fn f(p: Point) { let Point { it } = p; }")
        check("bool", "struct Pair(u8, bool); fn f(p: Pair) { let Pair(_, it) = p; }")
        check("u8", "fn f(p: [u8; 3]) { let [it, ..] = p; }")
        check("u8", "fn f(p: &u8) { let &it = p; }")
        check("&u8", "fn f(p: u8) { let ref it = p; }")
        check("u8", "fn f(p: u8) { let it @ 1..=5 = p else { return }; }")
    }

    fun `test a pattern of a reference binds references`() {
        check("&char", "fn f(p: &(u8, char)) { let (_, it) = p; }")
        check("&mut u8", "struct Point { x: u8 } fn f(p: &mut Point) { let Point { x: it } = p; }")
        check("&u8", "$option\nfn f(o: &Option<u8>) { if let Some(it) = o {} }")
    }

    fun `test a variant's fields take the value's arguments`() {
        check("u8", "$option\nfn f(o: Option<u8>) { match o { Some(it) => {}, None => {} } }")
        check("u8", "$option\nfn f(o: Option<u8>) { if let Some(it) = o {} }")
        check("u8", "$option\nfn f(o: Option<u8>) { while let Some(it) = o {} }")
        check("(u8, bool)", "$option\nfn f(o: Option<(u8, bool)>) { let Some(it) = o else { return }; }")
        check("char", "enum Shape<T> { Round { size: T } } fn f(s: Shape<char>) { let Shape::Round { size: it } = s; }")
    }

    // Loops

    fun `test a loop's variable`() {
        check("u8", "fn f(a: [u8; 4]) { for it in a {} }")
        check("&u8", "fn f(a: &[u8]) { for it in a {} }")
        check("&mut u8", "fn f(a: &mut [u8; 4]) { for it in a {} }")
        check(
            "char",
            """
            trait Iterator { type Item; fn next(&mut self) -> Option<Self::Item>; }
            struct Letters;
            impl Iterator for Letters { type Item = char; fn next(&mut self) -> Option<char> { loop {} } }
            fn f(a: Letters) { for it in a {} }
            """,
        )
        check(
            "u8",
            """
            trait Iterator { type Item; }
            fn f<I: Iterator<Item = u8>>(a: I) { for it in a {} }
            """,
        )
    }

    // Traits

    fun `test a bound's method`() {
        check("u8", "trait Sized2 { fn size(&self) -> u8; } fn f<T: Sized2>(a: T) { let it = a.size(); }")
        check("u8", "trait Sized2 { fn size(&self) -> u8; } fn f<T>(a: T) where T: Sized2 { let it = a.size(); }")
        check("u8", "trait Sized2 { fn size(&self) -> u8; } fn f(a: &dyn Sized2) { let it = a.size(); }")
        check("u8", "trait Sized2 { fn size(&self) -> u8; } fn f(a: impl Sized2) { let it = a.size(); }")
        check("u8", "trait A { fn size(&self) -> u8; } trait B: A {} fn f<T: B>(a: T) { let it = a.size(); }")
    }

    fun `test a trait's method of a type`() {
        val shape = """
            trait Shape { fn area(&self) -> u32; fn copy(&self) -> Self; fn double(&self) -> u32 { 2 } }
            struct Square;
            impl Shape for Square { fn area(&self) -> u32 { 1 } fn copy(&self) -> Self { Square } }
        """.trimIndent()
        check("u32", "$shape\nfn f(s: Square) { let it = s.area(); }")
        check("u32", "$shape\nfn f(s: Square) { let it = s.double(); }")
        check("Square", "$shape\nfn f(s: Square) { let it = s.copy(); }")
        check("T", "$shape\nfn f<T: Shape>(s: T) { let it = s.copy(); }")
    }

    fun `test an associated type`() {
        val source = """
            trait Source { type Item; fn get(&self) -> Self::Item; }
            struct Bytes;
            impl Source for Bytes { type Item = u8; fn get(&self) -> u8 { 1 } }
            struct Twice<S>(S);
            impl<S: Source> Source for Twice<S> { type Item = (S::Item, S::Item); fn get(&self) -> Self::Item { loop {} } }
        """.trimIndent()
        check("u8", "$source\nfn f(s: Bytes) { let it = s.get(); }")
        check("(u8, u8)", "$source\nfn f(s: Twice<Bytes>) { let it = s.get(); }")
        check("T::Item", "$source\nfn f<T: Source>(s: T) { let it = s.get(); }")
        check("bool", "$source\nfn f<T: Source<Item = bool>>(s: T) { let it = s.get(); }")
    }

    fun `test a method through what a type dereferences to`() {
        check(
            "u8",
            """
            trait Deref { type Target; fn deref(&self) -> &Self::Target; }
            struct Inner; impl Inner { fn size(&self) -> u8 { 1 } }
            struct Outer;
            impl Deref for Outer { type Target = Inner; fn deref(&self) -> &Inner { loop {} } }
            fn f(o: Outer) { let it = o.size(); }
            """,
        )
    }

    fun `test a derived trait's method`() {
        check("Point", "trait Clone { fn clone(&self) -> Self; } #[derive(Clone)] struct Point; fn f(p: &Point) { let it = p.clone(); }")
    }

    fun `test an associated type's bound`() {
        check(
            "u8",
            """
            trait Iterator { type Item; fn next(&mut self) -> Self::Item; }
            trait IntoIterator { type Item; type IntoIter: Iterator<Item = Self::Item>; fn into_iter(self) -> Self::IntoIter; }
            fn f<I: IntoIterator<Item = u8>>(a: I) { let mut all = a.into_iter(); let it = all.next(); }
            """,
        )
    }

    fun `test a default argument is not written`() {
        check("List<u8>", "struct Global; struct List<T, A = Global>(T, A); fn f(a: List<u8>) { let it = a; }")
        check("List<u8, u8>", "struct Global; struct List<T, A = Global>(T, A); fn f(a: List<u8, u8>) { let it = a; }")
    }

    fun `test try and index`() {
        check("u8", "$option\nfn f(o: Option<u8>) -> Option<u8> { let it = o?; None }")
        check("u8", "fn f(a: [u8; 4]) { let it = a[0]; }")
        check("char", "fn f(a: &[char]) { let it = a[0]; }")
    }

    fun `test a type that names itself ends`() {
        check("_", "fn f() { let it = it; }")
        check("_", "type A = B; type B = A; fn f(a: A) { let it = a; }")
    }
}
