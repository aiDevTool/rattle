package ai.dev.tools.rattle.resolve

/** The names of Rattle's code in the AnTT text of contracts. */
class RtClauseResolveTest : RtResolveTestBase() {
    fun `test a parameter in a clause`() = check(
        """
        fn max(⟪x⟫: u8, y: u8) -> u8
            requires { ⟦x⟧ < 9 }
            ensures { result ≡ specs.larger ⟦x⟧ y }
        { if x < y { y } else { x } }
        """,
    )

    fun `test a parameter with a projection`() = check(
        """
        fn push(⟪items⟫: &mut Vec<u8>, value: u8)
            ensures { ⟦items⟧.new ≡ ⟦items⟧.old ++ [ value ] }
        {}
        """,
    )

    fun `test a name after a dot is no parameter`() = check(
        """
        fn f(old: u8, items: &mut Vec<u8>)
            ensures { items.⟦old⟧ ≡ items.new }
        {}
        """,
    )

    fun `test result names nothing`() = check(
        """
        fn f(x: u8) -> u8
            ensures { ⟦result⟧ ≡ x }
        { x }
        """,
    )

    fun `test self in a clause`() = check(
        """
        struct Stack { len: usize }
        impl Stack {
            fn pop(&mut ⟪self⟫) -> u8
                requires { 0 < length ⟦self⟧.old }
            { 0 }
        }
        """,
    )

    fun `test a ghost parameter`() = check(
        """
        fn below(n: u8) -> u8
            ghost ⟪limit⟫: { ℕ }
            requires { n < ⟦limit⟧ }
        { n }
        """,
    )

    fun `test a name that a lambda binds`() = check(
        """
        fn f(it: u8, n: u8)
            ensures { specs.AllDone (λ it. F-Fn.post ⟦it⟧ tt) n }
        {}
        """,
    )

    fun `test a name that a telescope binds`() = check(
        """
        fn f(i: u8, n: u8)
            ensures { (i : ℕ) → ⟦i⟧ < n → ⊤ }
        {}
        """,
    )

    fun `test a name that a let binds`() = check(
        """
        fn f(sum: u8, n: u8)
            ensures { let sum = n + 1 in ⟦sum⟧ ≡ n }
        {}
        """,
    )

    fun `test a parameter beside a bound name`() = check(
        """
        fn f(i: u8, ⟪n⟫: u8)
            ensures { (i : ℕ) → i < ⟦n⟧ → ⊤ }
        {}
        """,
    )

    fun `test a parameter with a reserved name`() = check(
        """
        fn f(⟪data⟫: u8)
            requires { ⟦«data»⟧ < 9 }
        {}
        """,
    )

    fun `test a name in a comment or a text is no parameter`() = check(
        """
        fn f(x: u8)
            requires { -- ⟦x⟧ is small
                0 < 9 }
        {}
        """,
    )

    fun `test a clause of a closure`() = check(
        """
        fn f(⟪size⟫: usize) {
            let next = |n: u8| -> u8
                requires { n < ⟦size⟧ }
            { n + 1 };
        }
        """,
    )

    fun `test a closure's parameter in its clause`() = check(
        """
        fn f(size: usize) {
            let next = |⟪n⟫: u8| -> u8
                requires { ⟦n⟧ < size }
            { n + 1 };
        }
        """,
    )

    fun `test a variable in prove`() = check(
        """
        fn f(n: u8) {
            let ⟪half⟫ = n / 2;
            prove! { ⟦half⟧ ≤ n }
        }
        """,
    )

    fun `test a field in an invariant`() = check(
        """
        pub struct Even {
            ⟪n⟫: u8,
            ghost even: { ⟦n⟧ % 2 ≡ 0 },
        }
        """,
    )

    fun `test a field of two in an invariant`() = check(
        """
        pub struct Stack<T> {
            slots: [Slot<T>; 8],
            ⟪len⟫: usize,
            ghost packed: { ⟦len⟧ ≤ 8 × specs.AreFullIn slots 0 ⟦len⟧ },
        }
        """,
    )

    fun `test a ghost member names nothing of the code`() = check(
        """
        struct Even { n: u8 }
        impl Model for Even {
            ghost Value = { ℕ };
            ghost Even = { λ n. ⟦n⟧ };
        }
        """,
    )

    fun `test the names of a clause's text`() {
        fun names(text: String) = RtClauseReferences.names(text).map { it.name }
        assertEquals(listOf("result", "specs", "x", "y"), names("result ≡ specs.larger x y"))
        assertEquals(listOf("items", "items", "value"), names("items.new ≡ items.old ++ [ value ]"))
        assertEquals(listOf("specs", "work", "tt", "items"), names("specs.AllDone (λ it. F-Fn.post work.now it tt) items"))
        assertEquals(listOf("ℕ", "n"), names("(i j : ℕ) → i < n → ⊤"))
        assertEquals(listOf("data"), names("«data»"))
        assertEquals(listOf("x"), names("x {- y -} -- z"))
        assertEquals(listOf("n", "n"), names("let (a, b) = n in a + b ≡ n"))
        assertEquals(emptyList<String>(), names(""))
        assertEquals("«data»", RtClauseReferences.spell("data"))
        assertEquals("«Type»", RtClauseReferences.spell("Type"))
        assertEquals("size", RtClauseReferences.spell("size"))
    }
}
