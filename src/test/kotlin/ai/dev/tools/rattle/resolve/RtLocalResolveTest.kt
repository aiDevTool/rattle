package ai.dev.tools.rattle.resolve

/** Names that mean something of the same function: variables, parameters, labels, generic parameters. */
class RtLocalResolveTest : RtResolveTestBase() {
    fun `test a variable`() = check(
        """
        fn main() {
            let ⟪x⟫ = 1;
            ⟦x⟧;
        }
        """,
    )

    fun `test a variable is not seen above its let`() = check(
        """
        fn main() {
            ⟦x⟧;
            let x = 1;
        }
        """,
    )

    fun `test a let does not see its own variable`() = check(
        """
        fn main() {
            let ⟪x⟫ = 1;
            let x = ⟦x⟧ + 1;
        }
        """,
    )

    fun `test the nearest let shadows`() = check(
        """
        fn main() {
            let x = 1;
            let ⟪x⟫ = 2;
            ⟦x⟧;
        }
        """,
    )

    fun `test a variable of an outer block`() = check(
        """
        fn main() {
            let ⟪x⟫ = 1;
            {
                let y = 2;
                { ⟦x⟧ + y }
            }
        }
        """,
    )

    fun `test a variable of an inner block is not seen after it`() = check(
        """
        fn main() {
            { let x = 1; }
            ⟦x⟧;
        }
        """,
    )

    fun `test a parameter`() = check(
        """
        fn double(⟪n⟫: u8) -> u8 { ⟦n⟧ * 2 }
        """,
    )

    fun `test a parameter of a tuple pattern`() = check(
        """
        fn sum((a, ⟪b⟫): (u8, u8)) -> u8 { a + ⟦b⟧ }
        """,
    )

    fun `test a mutable variable`() = check(
        """
        fn main() {
            let mut ⟪count⟫ = 0;
            ⟦count⟧ += 1;
        }
        """,
    )

    fun `test a variable of a tuple pattern`() = check(
        """
        fn main() {
            let (a, ⟪b⟫) = (1, 2);
            a + ⟦b⟧;
        }
        """,
    )

    fun `test a variable of a struct pattern`() = check(
        """
        struct Point { x: u8, y: u8 }
        fn f(p: Point) -> u8 {
            let Point { x: ⟪a⟫, y } = p;
            ⟦a⟧ + y
        }
        """,
    )

    fun `test a variable of a shorthand field`() = check(
        """
        struct Point { x: u8, y: u8 }
        fn f(p: Point) -> u8 {
            let Point { x, ⟪y⟫ } = p;
            x + ⟦y⟧
        }
        """,
    )

    fun `test a variable with a subpattern`() = check(
        """
        fn f(n: u8) -> u8 {
            match n {
                ⟪small⟫ @ 0..=9 => ⟦small⟧,
                _ => 0,
            }
        }
        """,
    )

    fun `test a variable of a match arm`() = check(
        """
        enum Shape { Dot, Circle(f64) }
        fn area(shape: Shape) -> f64 {
            match shape {
                Shape::Dot => 0.0,
                Shape::Circle(⟪r⟫) => ⟦r⟧ * r,
            }
        }
        """,
    )

    fun `test a match arm does not see another arm`() = check(
        """
        fn f(a: Option<u8>) -> u8 {
            match a {
                Wrap(x) => 0,
                _ => ⟦x⟧,
            }
        }
        """,
    )

    fun `test a guard sees the arm's variable`() = check(
        """
        fn f(a: Option<u8>) -> u8 {
            match a {
                Wrap(⟪x⟫) if ⟦x⟧ > 2 => 0,
                _ => 1,
            }
        }
        """,
    )

    fun `test the first alternative declares`() = check(
        """
        fn f(a: E) -> u8 {
            match a {
                E::A(⟪x⟫) | E::B(x) => ⟦x⟧,
            }
        }
        """,
    )

    fun `test if let`() = check(
        """
        fn f(a: Option<u8>) -> u8 {
            if let Wrap(⟪x⟫) = a { ⟦x⟧ } else { 0 }
        }
        """,
    )

    fun `test else does not see the variable of if let`() = check(
        """
        fn f(a: Option<u8>) -> u8 {
            if let Wrap(x) = a { 0 } else { ⟦x⟧ }
        }
        """,
    )

    fun `test the value of if let does not see its variable`() = check(
        """
        fn f(⟪x⟫: Option<u8>) -> u8 {
            if let Wrap(x) = ⟦x⟧ { 0 } else { 1 }
        }
        """,
    )

    fun `test a chain of lets`() = check(
        """
        fn f(a: Option<u8>, b: Option<u8>) -> u8 {
            if let Wrap(⟪x⟫) = a && let Wrap(y) = b && ⟦x⟧ < y { ⟦x⟧ + y } else { 0 }
        }
        """,
    )

    fun `test the later let of a chain`() = check(
        """
        fn f(a: Option<u8>, b: Option<u8>) -> u8 {
            if let Wrap(x) = a && let Wrap(⟪y⟫) = b { x + ⟦y⟧ } else { 0 }
        }
        """,
    )

    fun `test while let`() = check(
        """
        fn f(mut stack: Stack) {
            while let Wrap(⟪top⟫) = stack.pop() { use_it(⟦top⟧); }
        }
        """,
    )

    fun `test let else`() = check(
        """
        fn f(a: Option<u8>) -> u8 {
            let Wrap(⟪x⟫) = a else { return 0 };
            ⟦x⟧
        }
        """,
    )

    fun `test for`() = check(
        """
        fn f(items: &[u8]) {
            for ⟪item⟫ in items { use_it(⟦item⟧); }
        }
        """,
    )

    fun `test the range of a for does not see its variable`() = check(
        """
        fn f(⟪i⟫: u8) {
            for i in 0..⟦i⟧ {}
        }
        """,
    )

    fun `test a closure's parameter`() = check(
        """
        fn main() {
            let add = |⟪a⟫: u8, b: u8| ⟦a⟧ + b;
        }
        """,
    )

    fun `test a closure sees the variables around it`() = check(
        """
        fn main() {
            let ⟪base⟫ = 1;
            let add = |a: u8| a + ⟦base⟧;
        }
        """,
    )

    fun `test a closure's parameter is not seen after it`() = check(
        """
        fn main() {
            let add = |a: u8| a;
            ⟦a⟧;
        }
        """,
    )

    fun `test a nested function does not see the variables around it`() = check(
        """
        fn main() {
            let x = 1;
            fn inner() -> u8 { ⟦x⟧ }
        }
        """,
    )

    fun `test a nested function does not see the parameters around it`() = check(
        """
        fn outer(x: u8) {
            fn inner() -> u8 { ⟦x⟧ }
        }
        """,
    )

    fun `test a constant in a function does not see its variables`() = check(
        """
        fn main() {
            let x = 1;
            const N: u8 = ⟦x⟧;
        }
        """,
    )

    fun `test a function of a block is seen above its line`() = check(
        """
        fn main() {
            ⟦helper⟧();
            fn ⟪helper⟫() {}
        }
        """,
    )

    fun `test a function of a block is not seen outside`() = check(
        """
        fn main() {
            { fn helper() {} }
            ⟦helper⟧();
        }
        """,
    )

    fun `test a variable shadows a function`() = check(
        """
        fn value() -> u8 { 1 }
        fn main() {
            let ⟪value⟫ = 2;
            ⟦value⟧;
        }
        """,
    )

    fun `test a function is seen above a variable of its name`() = check(
        """
        fn ⟪value⟫() -> u8 { 1 }
        fn main() {
            ⟦value⟧();
            let value = 2;
        }
        """,
    )

    fun `test a variable of a macro's arguments`() = check(
        """
        fn main() {
            let ⟪x⟫ = 1;
            assert!(⟦x⟧ > 0, "it is {}", ⟦x⟧);
            let all = vec![⟦x⟧; 3];
        }
        """,
    )

    fun `test self`() = check(
        """
        struct Counter { n: u8 }
        impl Counter {
            fn get(&⟪self⟫) -> u8 { ⟦self⟧.n }
        }
        """,
    )

    fun `test self in a closure`() = check(
        """
        struct Counter { n: u8 }
        impl Counter {
            fn get(&mut ⟪self⟫) -> u8 { let f = || ⟦self⟧.n; f() }
        }
        """,
    )

    // Labels

    fun `test a label`() = check(
        """
        fn main() {
            ⟪'outer⟫: loop {
                loop { break ⟦'outer⟧; }
            }
        }
        """,
    )

    fun `test continue with a label`() = check(
        """
        fn main() {
            ⟪'rows⟫: for row in 0..3 {
                for column in 0..3 { continue ⟦'rows⟧; }
            }
        }
        """,
    )

    fun `test the nearest label`() = check(
        """
        fn main() {
            'a: loop {
                ⟪'a⟫: while true { break ⟦'a⟧; }
            }
        }
        """,
    )

    fun `test a label of a block`() = check(
        """
        fn main() {
            let x = ⟪'found⟫: { break ⟦'found⟧ 1; };
        }
        """,
    )

    fun `test a closure does not see a label around it`() = check(
        """
        fn main() {
            'outer: loop {
                let f = || { break ⟦'outer⟧; };
            }
        }
        """,
    )

    fun `test a label that is not there`() = check(
        """
        fn main() {
            loop { break ⟦'outer⟧; }
        }
        """,
    )

    // Generic parameters

    fun `test a type parameter`() = check(
        """
        fn first<⟪T⟫>(items: &[⟦T⟧]) -> &⟦T⟧ { &items[0] }
        """,
    )

    fun `test a type parameter in a body`() = check(
        """
        fn make<⟪T⟫: Default>() -> T { let x: ⟦T⟧ = ⟦T⟧::default(); x }
        """,
    )

    fun `test a type parameter in where`() = check(
        """
        fn show<⟪T⟫>(item: T) where ⟦T⟧: Debug {}
        """,
    )

    fun `test a struct's type parameter`() = check(
        """
        struct Stack<⟪T⟫> { items: Vec<⟦T⟧>, top: Option<⟦T⟧> }
        """,
    )

    fun `test an enum's type parameter`() = check(
        """
        enum Maybe<⟪T⟫> { Just(⟦T⟧), Nothing }
        """,
    )

    fun `test an impl's type parameter`() = check(
        """
        struct Stack<T> { items: Vec<T> }
        impl<⟪T⟫> Stack<⟦T⟧> {
            fn push(&mut self, item: ⟦T⟧) {}
        }
        """,
    )

    fun `test a trait's type parameter`() = check(
        """
        trait Convert<⟪T⟫> { fn convert(&self) -> ⟦T⟧; }
        """,
    )

    fun `test an alias's type parameter`() = check(
        """
        type Pair<⟪T⟫> = (⟦T⟧, ⟦T⟧);
        """,
    )

    fun `test a method's parameter shadows the impl's`() = check(
        """
        struct S<T> { t: T }
        impl<T> S<T> {
            fn map<⟪T⟫>(x: ⟦T⟧) {}
        }
        """,
    )

    fun `test a nested function does not see the type parameters around it`() = check(
        """
        fn outer<T>() {
            fn inner(x: ⟦T⟧) {}
        }
        """,
    )

    fun `test a const parameter`() = check(
        """
        fn zeros<const ⟪N⟫: usize>() -> [u8; ⟦N⟧] { [0; ⟦N⟧] }
        """,
    )

    fun `test a lifetime`() = check(
        """
        fn longest<⟪'a⟫>(x: &⟦'a⟧ str, y: &⟦'a⟧ str) -> &⟦'a⟧ str { x }
        """,
    )

    fun `test a lifetime of a struct`() = check(
        """
        struct View<⟪'a⟫> { text: &⟦'a⟧ str, other: Other<⟦'a⟧> }
        """,
    )

    fun `test a lifetime of an impl`() = check(
        """
        struct View<'a> { text: &'a str }
        impl<⟪'a⟫> View<⟦'a⟧> {
            fn text(&⟦'a⟧ self) -> &⟦'a⟧ str { self.text }
        }
        """,
    )

    fun `test a lifetime's bound`() = check(
        """
        fn f<⟪'a⟫, 'b: ⟦'a⟧, T: ⟦'a⟧>(x: &'b T) where T: Copy + ⟦'a⟧ {}
        """,
    )

    fun `test a lifetime of for`() = check(
        """
        fn call<F>(f: F) where for<⟪'a⟫> F: Fn(&⟦'a⟧ str) -> &⟦'a⟧ str {}
        """,
    )

    fun `test a lifetime of a function pointer`() = check(
        """
        type Pick = for<⟪'a⟫> fn(&⟦'a⟧ str) -> &⟦'a⟧ str;
        """,
    )

    fun `test static is no reference`() = check(
        """
        fn f<'a>(x: &⟦'static⟧ str) {}
        """,
    )

    fun `test a lifetime that is not there`() = check(
        """
        fn f(x: &⟦'a⟧ str) {}
        """,
    )

    // Constants in patterns

    fun `test a lone name that is a constant`() = check(
        """
        const ⟪LIMIT⟫: u8 = 9;
        fn f(n: u8) -> bool {
            match n {
                ⟦LIMIT⟧ => true,
                _ => false,
            }
        }
        """,
    )

    fun `test a lone name that is a variant`() = check(
        """
        enum Light { ⟪On⟫, Off }
        use Light::*;
        fn f(light: Light) -> bool {
            match light {
                ⟦On⟧ => true,
                Off => false,
            }
        }
        """,
    )

    fun `test a lone name that is a struct`() = check(
        """
        struct ⟪Unit⟫;
        fn f(unit: Unit) {
            let ⟦Unit⟧ = unit;
        }
        """,
    )

    fun `test a name of a constant is no variable`() = check(
        """
        const LIMIT: u8 = 9;
        fn ⟪f⟫(n: u8) -> u8 {
            match n {
                LIMIT => 0,
                other => ⟦f⟧(other),
            }
        }
        """,
    )

    fun `test a constant in a pattern declares nothing`() = check(
        """
        const ⟪LIMIT⟫: u8 = 9;
        fn f(n: u8) -> u8 {
            match n {
                LIMIT => ⟦LIMIT⟧,
                _ => 0,
            }
        }
        """,
    )

    fun `test a mutable name is a variable whatever else has the name`() = check(
        """
        const x: u8 = 9;
        fn f(n: u8) -> u8 {
            let mut ⟪x⟫ = n;
            ⟦x⟧
        }
        """,
    )
}
