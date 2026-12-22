package ai.dev.tools.rattle.resolve

/** Names that mean items of one file: paths, imports, modules, impls, fields and methods. */
class RtItemResolveTest : RtResolveTestBase() {
    fun `test a function`() = check(
        """
        fn ⟪helper⟫() {}
        fn main() { ⟦helper⟧(); }
        """,
    )

    fun `test a function below`() = check(
        """
        fn main() { ⟦helper⟧(); }
        fn ⟪helper⟫() {}
        """,
    )

    fun `test a name that is not there`() = check(
        """
        fn main() { ⟦helper⟧(); }
        """,
    )

    fun `test a struct as a type`() = check(
        """
        struct ⟪Point⟫ { x: u8 }
        fn f(p: ⟦Point⟧) -> &⟦Point⟧ { let q: Vec<⟦Point⟧> = Vec::new(); todo!() }
        """,
    )

    fun `test a struct's literal`() = check(
        """
        struct ⟪Point⟫ { x: u8 }
        fn f() { let p = ⟦Point⟧ { x: 1 }; }
        """,
    )

    fun `test a struct's pattern`() = check(
        """
        struct ⟪Point⟫ { x: u8 }
        fn f(p: Point) { let ⟦Point⟧ { x } = p; }
        """,
    )

    fun `test a tuple struct's call`() = check(
        """
        struct ⟪Meters⟫(u32);
        fn f() -> Meters { ⟦Meters⟧(3) }
        """,
    )

    fun `test a tuple struct's pattern`() = check(
        """
        struct ⟪Meters⟫(u32);
        fn f(m: Meters) -> u32 { let ⟦Meters⟧(n) = m; n }
        """,
    )

    fun `test a type and a function of one name`() = check(
        """
        struct Shape { n: u8 }
        fn ⟪Shape⟫() -> u8 { 1 }
        fn main() { ⟦Shape⟧(); }
        """,
    )

    fun `test a type where a function has its name`() = check(
        """
        struct ⟪Shape⟫ { n: u8 }
        fn Shape() -> u8 { 1 }
        fn main(s: ⟦Shape⟧) {}
        """,
    )

    fun `test a constant`() = check(
        """
        const ⟪LIMIT⟫: usize = 8;
        static BUFFER: [u8; ⟦LIMIT⟧] = [0; ⟦LIMIT⟧];
        """,
    )

    fun `test a static`() = check(
        """
        static ⟪COUNT⟫: u8 = 0;
        fn f() -> u8 { ⟦COUNT⟧ }
        """,
    )

    fun `test a type alias`() = check(
        """
        type ⟪Bytes⟫ = Vec<u8>;
        fn f(b: ⟦Bytes⟧) {}
        """,
    )

    fun `test a trait in a bound`() = check(
        """
        trait ⟪Score⟫ { fn score(&self) -> u8; }
        fn total<T: ⟦Score⟧>(items: &[T]) where T: ⟦Score⟧ {}
        fn any(item: &dyn ⟦Score⟧, other: impl ⟦Score⟧) {}
        """,
    )

    fun `test a trait in an impl`() = check(
        """
        trait ⟪Score⟫ { fn score(&self) -> u8; }
        struct Card;
        impl ⟦Score⟧ for Card { fn score(&self) -> u8 { 1 } }
        """,
    )

    fun `test an impl's type`() = check(
        """
        struct ⟪Card⟫;
        impl ⟦Card⟧ {}
        impl Drop for ⟦Card⟧ {}
        """,
    )

    // Variants

    fun `test a variant`() = check(
        """
        enum Shape { ⟪Dot⟫, Circle(f64) }
        fn f() -> Shape { Shape::⟦Dot⟧ }
        """,
    )

    fun `test an enum before its variant`() = check(
        """
        enum ⟪Shape⟫ { Dot, Circle(f64) }
        fn f() -> Shape { ⟦Shape⟧::Dot }
        """,
    )

    fun `test a variant with a tuple`() = check(
        """
        enum Shape { Dot, ⟪Circle⟫(f64) }
        fn f(s: Shape) {
            let c = Shape::⟦Circle⟧(1.0);
            match s { Shape::⟦Circle⟧(r) => {}, _ => {} }
        }
        """,
    )

    fun `test a variant with fields`() = check(
        """
        enum Shape { ⟪Rect⟫ { w: f64, h: f64 } }
        fn f(s: Shape) {
            let r = Shape::⟦Rect⟧ { w: 1.0, h: 2.0 };
            match s { Shape::⟦Rect⟧ { w, h } => {} }
        }
        """,
    )

    fun `test a variant through Self`() = check(
        """
        enum Light { ⟪On⟫, Off }
        impl Light {
            fn flip(self) -> Light { match self { Self::⟦On⟧ => Self::Off, Self::Off => Self::⟦On⟧ } }
        }
        """,
    )

    fun `test a variant through an alias`() = check(
        """
        enum Light { ⟪On⟫, Off }
        type Lamp = Light;
        fn f() -> Light { Lamp::⟦On⟧ }
        """,
    )

    // Modules

    fun `test a function of a module`() = check(
        """
        mod inner { pub fn ⟪helper⟫() {} }
        fn main() { inner::⟦helper⟧(); }
        """,
    )

    fun `test a module`() = check(
        """
        mod ⟪inner⟫ { pub fn helper() {} }
        fn main() { ⟦inner⟧::helper(); }
        """,
    )

    fun `test nested modules`() = check(
        """
        mod a { pub mod b { pub struct ⟪Deep⟫; } }
        fn f(x: a::b::⟦Deep⟧) {}
        """,
    )

    fun `test a module does not see its parent's items`() = check(
        """
        fn helper() {}
        mod inner { fn f() { ⟦helper⟧(); } }
        """,
    )

    fun `test super`() = check(
        """
        fn ⟪helper⟫() {}
        mod inner { fn f() { super::⟦helper⟧(); } }
        """,
    )

    fun `test super twice`() = check(
        """
        fn ⟪helper⟫() {}
        mod a { mod b { fn f() { super::super::⟦helper⟧(); } } }
        """,
    )

    fun `test super names the module`() = check(
        """
        mod ⟪a⟫ { mod b { fn f() { ⟦super⟧::g(); } } fn g() {} }
        """,
    )

    fun `test self as a module`() = check(
        """
        mod a {
            fn ⟪g⟫() {}
            fn f() { self::⟦g⟧(); }
        }
        """,
    )

    fun `test crate`() = check(
        """
        fn ⟪helper⟫() {}
        mod a { mod b { fn f() { crate::⟦helper⟧(); } } }
        """,
    )

    fun `test crate names the file`() = check(
        """
        ⟪⟫fn helper() {}
        mod a { fn f() { ⟦crate⟧::helper(); } }
        """,
    )

    fun `test a function's items are not its module's`() = check(
        """
        fn main() { fn local() {} }
        mod inner { fn f() { super::⟦local⟧(); } }
        """,
    )

    // Imports

    fun `test an import`() = check(
        """
        mod shapes { pub struct ⟪Circle⟫; }
        use shapes::Circle;
        fn f(c: ⟦Circle⟧) {}
        """,
    )

    fun `test the name of an import`() = check(
        """
        mod shapes { pub struct ⟪Circle⟫; }
        use shapes::⟦Circle⟧;
        """,
    )

    fun `test the module of an import`() = check(
        """
        mod ⟪shapes⟫ { pub struct Circle; }
        use ⟦shapes⟧::Circle;
        """,
    )

    fun `test an import's group`() = check(
        """
        mod shapes { pub struct Circle; pub struct ⟪Square⟫; }
        use shapes::{Circle, ⟦Square⟧};
        fn f(s: ⟦Square⟧) {}
        """,
    )

    fun `test a nested group`() = check(
        """
        mod a { pub mod b { pub fn ⟪f⟫() {} pub fn g() {} } pub fn h() {} }
        use a::{b::{⟦f⟧, g}, h};
        fn main() { ⟦f⟧(); }
        """,
    )

    fun `test an import with an alias`() = check(
        """
        mod shapes { pub struct ⟪Circle⟫; }
        use shapes::Circle as Round;
        fn f(c: ⟦Round⟧) {}
        """,
    )

    fun `test an alias hides the name`() = check(
        """
        mod shapes { pub struct Circle; }
        use shapes::Circle as Round;
        fn f(c: ⟦Circle⟧) {}
        """,
    )

    fun `test self in a group`() = check(
        """
        mod ⟪shapes⟫ { pub struct Circle; }
        use shapes::{self, Circle};
        fn f(c: ⟦shapes⟧::Circle) {}
        """,
    )

    fun `test a glob`() = check(
        """
        mod shapes { pub struct ⟪Circle⟫; }
        use shapes::*;
        fn f(c: ⟦Circle⟧) {}
        """,
    )

    fun `test a glob of an enum`() = check(
        """
        enum Light { ⟪On⟫, Off }
        use Light::*;
        fn f() -> Light { ⟦On⟧ }
        """,
    )

    fun `test a module's item wins over a glob`() = check(
        """
        mod shapes { pub struct Circle; }
        use shapes::*;
        struct ⟪Circle⟫;
        fn f(c: ⟦Circle⟧) {}
        """,
    )

    fun `test an import through an import`() = check(
        """
        mod a { pub struct ⟪Deep⟫; }
        mod b { pub use super::a::Deep; }
        use b::Deep;
        fn f(x: ⟦Deep⟧) {}
        """,
    )

    fun `test an import with crate`() = check(
        """
        mod a { pub struct ⟪Deep⟫; }
        mod b { use crate::a::Deep; fn f(x: ⟦Deep⟧) {} }
        """,
    )

    fun `test an import with self`() = check(
        """
        mod a { pub struct ⟪Deep⟫; }
        use self::a::⟦Deep⟧;
        """,
    )

    fun `test an import in a function`() = check(
        """
        mod a { pub fn ⟪run⟫() {} }
        fn main() {
            use a::run;
            ⟦run⟧();
        }
        """,
    )

    fun `test an import of a function is not seen outside it`() = check(
        """
        mod a { pub fn run() {} }
        fn main() { use a::run; }
        fn other() { ⟦run⟧(); }
        """,
    )

    fun `test imports that name each other end`() = check(
        """
        use b::X;
        mod b { pub use super::X; }
        fn f(x: ⟦X⟧) {}
        """,
    )

    fun `test globs that name each other end`() = check(
        """
        mod a { pub use super::b::*; }
        mod b { pub use super::a::*; }
        fn f(x: a::⟦X⟧) {}
        """,
    )

    fun `test an import of two kinds`() = check(
        """
        mod a { pub struct ⟪Name⟫ { n: u8 } pub fn Name() {} }
        use a::Name;
        fn f(x: ⟦Name⟧) {}
        """,
    )

    fun `test an import of two kinds as a value`() = check(
        """
        mod a { pub struct Name { n: u8 } pub fn ⟪Name⟫() {} }
        use a::Name;
        fn f() { ⟦Name⟧(); }
        """,
    )

    // Associated items

    fun `test an associated function`() = check(
        """
        struct Stack;
        impl Stack { fn ⟪new⟫() -> Stack { Stack } }
        fn main() { let s = Stack::⟦new⟧(); }
        """,
    )

    fun `test an associated function of a generic type`() = check(
        """
        struct Stack<T> { items: Vec<T> }
        impl<T> Stack<T> { fn ⟪new⟫() -> Stack<T> { todo!() } }
        fn main() { let s = Stack::<u8>::⟦new⟧(); }
        """,
    )

    fun `test an associated function through Self`() = check(
        """
        struct Stack;
        impl Stack {
            fn ⟪new⟫() -> Self { Stack }
            fn again() -> Self { Self::⟦new⟧() }
        }
        """,
    )

    fun `test Self names the type`() = check(
        """
        struct ⟪Stack⟫;
        impl Stack {
            fn new() -> ⟦Self⟧ { ⟦Self⟧ }
        }
        """,
    )

    fun `test Self in a trait`() = check(
        """
        trait ⟪Shape⟫ {
            fn new() -> ⟦Self⟧;
        }
        """,
    )

    fun `test Self in a struct`() = check(
        """
        struct ⟪Node⟫ { next: Option<Box<⟦Self⟧>> }
        """,
    )

    fun `test an associated constant`() = check(
        """
        struct Limits;
        impl Limits { const ⟪MAX⟫: u8 = 9; }
        fn f() -> u8 { Limits::⟦MAX⟧ }
        """,
    )

    fun `test an associated function of an enum`() = check(
        """
        enum Light { On, Off }
        impl Light { fn ⟪dark⟫() -> Light { Light::Off } }
        fn f() -> Light { Light::⟦dark⟧() }
        """,
    )

    fun `test a trait's function through the impl's type`() = check(
        """
        trait Named { fn ⟪name⟫() -> u8 { 0 } }
        struct Card;
        impl Named for Card {}
        fn f() -> u8 { Card::⟦name⟧() }
        """,
    )

    fun `test an impl's function wins over its trait's`() = check(
        """
        trait Named { fn name() -> u8 { 0 } }
        struct Card;
        impl Named for Card { fn ⟪name⟫() -> u8 { 1 } }
        fn f() -> u8 { Card::⟦name⟧() }
        """,
    )

    fun `test a trait's function`() = check(
        """
        trait Named { fn ⟪name⟫() -> u8; }
        fn f<T: Named>() -> u8 { Named::⟦name⟧() }
        """,
    )

    fun `test a function of a type parameter's bound`() = check(
        """
        trait Named { fn ⟪name⟫() -> u8; }
        fn f<T: Named>() -> u8 { T::⟦name⟧() }
        """,
    )

    fun `test a function of a bound after where`() = check(
        """
        trait Named { fn ⟪name⟫() -> u8; }
        fn f<T>() -> u8 where T: Named { T::⟦name⟧() }
        """,
    )

    fun `test an associated type`() = check(
        """
        trait Container { type ⟪Item⟫; fn first(&self) -> Self::⟦Item⟧; }
        """,
    )

    fun `test an associated type of an impl`() = check(
        """
        trait Container { type Item; fn first(&self) -> Self::Item; }
        struct Bytes;
        impl Container for Bytes {
            type ⟪Item⟫ = u8;
            fn first(&self) -> Self::⟦Item⟧ { 0 }
        }
        """,
    )

    fun `test a qualified path`() = check(
        """
        trait Named { fn ⟪name⟫() -> u8; }
        struct Card;
        impl Named for Card { fn name() -> u8 { 1 } }
        fn f() -> u8 { <Card as Named>::⟦name⟧() }
        """,
    )

    fun `test the trait of a qualified path`() = check(
        """
        trait ⟪Named⟫ { fn name() -> u8; }
        struct Card;
        fn f() -> u8 { <Card as ⟦Named⟧>::name() }
        """,
    )

    fun `test an impl of another type of the same name`() = check(
        """
        mod a { pub struct Card; impl Card { pub fn new() {} } }
        struct Card;
        impl Card { fn ⟪new⟫() {} }
        fn f() { Card::⟦new⟧(); }
        """,
    )

    fun `test an impl in another module`() = check(
        """
        struct Card;
        mod more { impl super::Card { pub fn ⟪extra⟫() {} } }
        fn f() { Card::⟦extra⟧(); }
        """,
    )

    // Fields

    fun `test a field of a literal`() = check(
        """
        struct Point { ⟪x⟫: u8, y: u8 }
        fn f() -> Point { Point { ⟦x⟧: 1, y: 2 } }
        """,
    )

    fun `test a shorthand field of a literal`() {
        // The one word is the field and the variable.
        check(
            """
            struct Point { ⟪x⟫: u8, y: u8 }
            fn f(⟪x⟫: u8) -> Point { Point { ⟦x⟧, y: 2 } }
            """,
        )
    }

    fun `test a field of a pattern`() = check(
        """
        struct Point { ⟪x⟫: u8, y: u8 }
        fn f(p: Point) { let Point { ⟦x⟧: a, y: b } = p; }
        """,
    )

    fun `test a field of a variant's literal`() = check(
        """
        enum Shape { Rect { ⟪w⟫: f64, h: f64 } }
        fn f() -> Shape { Shape::Rect { ⟦w⟧: 1.0, h: 2.0 } }
        """,
    )

    fun `test a field of a literal through Self`() = check(
        """
        struct Point { ⟪x⟫: u8 }
        impl Point { fn new() -> Self { Self { ⟦x⟧: 1 } } }
        """,
    )

    fun `test a field of a literal through an alias`() = check(
        """
        struct Point { ⟪x⟫: u8 }
        type P = Point;
        fn f() -> P { P { ⟦x⟧: 1 } }
        """,
    )

    fun `test a field of self`() = check(
        """
        struct Counter { ⟪n⟫: u8 }
        impl Counter { fn get(&self) -> u8 { self.⟦n⟧ } }
        """,
    )

    fun `test a field of a parameter`() = check(
        """
        struct Point { ⟪x⟫: u8 }
        fn f(p: &Point) -> u8 { p.⟦x⟧ }
        """,
    )

    fun `test a field of a variable with a type`() = check(
        """
        struct Point { ⟪x⟫: u8 }
        fn f() -> u8 { let p: Point = make(); p.⟦x⟧ }
        """,
    )

    fun `test a field of a variable from a literal`() = check(
        """
        struct Point { ⟪x⟫: u8 }
        fn f() -> u8 { let p = Point { x: 1 }; p.⟦x⟧ }
        """,
    )

    fun `test a field of a call's result`() = check(
        """
        struct Point { ⟪x⟫: u8 }
        fn origin() -> Point { Point { x: 0 } }
        fn f() -> u8 { origin().⟦x⟧ }
        """,
    )

    fun `test a field of a field`() = check(
        """
        struct Point { ⟪x⟫: u8 }
        struct Line { from: Point, to: Point }
        fn f(line: &Line) -> u8 { line.from.⟦x⟧ }
        """,
    )

    fun `test a field of a constructor's result`() = check(
        """
        struct Point { ⟪x⟫: u8 }
        impl Point { fn new() -> Self { Point { x: 0 } } }
        fn f() -> u8 { Point::new().⟦x⟧ }
        """,
    )

    fun `test a field of an unknown type`() = check(
        """
        struct Point { x: u8 }
        fn f() -> u8 { make().⟦x⟧ }
        """,
    )

    fun `test a field of another struct of that name is not taken`() = check(
        """
        struct Point { x: u8 }
        struct Other { ⟪x⟫: u8 }
        fn f(o: Other) -> u8 { o.⟦x⟧ }
        """,
    )

    // Methods

    fun `test a method`() = check(
        """
        struct Counter { n: u8 }
        impl Counter { fn ⟪get⟫(&self) -> u8 { self.n } }
        fn f(c: &Counter) -> u8 { c.⟦get⟧() }
        """,
    )

    fun `test a method of self`() = check(
        """
        struct Counter { n: u8 }
        impl Counter {
            fn ⟪get⟫(&self) -> u8 { self.n }
            fn twice(&self) -> u8 { self.⟦get⟧() * 2 }
        }
        """,
    )

    fun `test a method of a trait's impl`() = check(
        """
        trait Score { fn score(&self) -> u8; }
        struct Card;
        impl Score for Card { fn ⟪score⟫(&self) -> u8 { 1 } }
        fn f(c: Card) -> u8 { c.⟦score⟧() }
        """,
    )

    fun `test a trait's own method`() = check(
        """
        trait Score { fn score(&self) -> u8; fn ⟪double⟫(&self) -> u8 { self.score() * 2 } }
        struct Card;
        impl Score for Card { fn score(&self) -> u8 { 1 } }
        fn f(c: Card) -> u8 { c.⟦double⟧() }
        """,
    )

    fun `test a method of a type parameter`() = check(
        """
        trait Score { fn ⟪score⟫(&self) -> u8; }
        fn f<T: Score>(item: &T) -> u8 { item.⟦score⟧() }
        """,
    )

    fun `test a method of self in a trait`() = check(
        """
        trait Score {
            fn ⟪score⟫(&self) -> u8;
            fn double(&self) -> u8 { self.⟦score⟧() * 2 }
        }
        """,
    )

    fun `test a chain of methods`() = check(
        """
        struct Builder;
        struct Built { n: u8 }
        impl Builder { fn new() -> Builder { Builder } fn size(self, n: u8) -> Builder { self } fn ⟪build⟫(self) -> Built { todo!() } }
        fn f() -> Built { Builder::new().size(1).⟦build⟧() }
        """,
    )

    fun `test a method of an unknown type`() = check(
        """
        struct Counter;
        impl Counter { fn get(&self) -> u8 { 0 } }
        fn f() -> u8 { make().⟦get⟧() }
        """,
    )

    fun `test a method with generic arguments`() = check(
        """
        struct Parser;
        impl Parser { fn ⟪parse⟫<T>(&self) -> T { todo!() } }
        fn f(p: Parser) -> u8 { p.⟦parse⟧::<u8>() }
        """,
    )

    // Macros

    fun `test a macro`() = check(
        """
        macro_rules! ⟪square⟫ { (${'$'}x:expr) => { ${'$'}x * ${'$'}x }; }
        fn f() -> u8 { ⟦square⟧!(3) }
        """,
    )

    fun `test a macro as an item`() = check(
        """
        macro_rules! ⟪make⟫ { () => {}; }
        ⟦make⟧! {}
        """,
    )

    fun `test a macro of a module above`() = check(
        """
        macro_rules! ⟪make⟫ { () => {}; }
        mod inner { fn f() { ⟦make⟧!(); } }
        """,
    )

    fun `test a macro is no value`() = check(
        """
        macro_rules! make { () => {}; }
        fn f() { ⟦make⟧(); }
        """,
    )

    // Attributes

    fun `test an attribute names nothing`() = check(
        """
        struct total;
        #[⟦total⟧]
        fn f() {}
        """,
    )

    fun `test a visibility's path`() = check(
        """
        mod ⟪a⟫ { pub(in crate::⟦a⟧) fn f() {} }
        """,
    )
}
