package ai.dev.tools.rattle.antt.resolve

/** Names that one file settles: its declarations, its blocks and the variables of its terms. */
class AnttLocalResolveTest : AnttResolveTestBase() {
    // Declarations

    fun `test a definition`() = check(
        """
        ⟪one : ℕ
        one = suc zero
        two : ℕ
        two = suc ⟦one
        """,
    )

    fun `test a definition below`() = check(
        """
        two : ℕ
        two = suc ⟦one
        ⟪one : ℕ
        one = suc zero
        """,
    )

    fun `test a clause's own name`() = check(
        """
        ⟪larger : ℕ → ℕ → ℕ
        ⟦larger x y = x
        """,
    )

    fun `test a name in a signature's type`() = check(
        """
        data ⟪Shape : Type 0 where
          dot : Shape
        area : ⟦Shape → ℕ
        """,
    )

    fun `test several names of one signature`() = check(
        """
        data Shape : Type 0 where
          circle ⟪square : ℕ → Shape
        unit : Shape
        unit = ⟦square one
        """,
    )

    fun `test a constructor`() = check(
        """
        data Shape : Type 0 where
          ⟪dot : Shape
        origin : Shape
        origin = ⟦dot
        """,
    )

    fun `test a constructor in a pattern`() = check(
        """
        data Shape : Type 0 where
          ⟪dot : Shape
          circle : ℕ → Shape
        area : Shape → ℕ
        area ⟦dot = zero
        """,
    )

    fun `test a constructor behind its type`() = check(
        """
        data Shape : Type 0 where
          ⟪dot : Shape
        origin : Shape
        origin = Shape.⟦dot
        """,
    )

    fun `test a data type in its own constructors`() = check(
        """
        data ⟪Tree : Type 0 where
          leaf : Tree
          node : ⟦Tree → ⟦Tree → Tree
        """,
    )

    fun `test a record`() = check(
        """
        record ⟪Point : Type 0 where
          x y : ℕ
        origin : ⟦Point
        """,
    )

    fun `test a record's field behind its name`() = check(
        """
        record Point : Type 0 where
          x ⟪y : ℕ
        height : Point → ℕ
        height p = Point.⟦y p
        """,
    )

    fun `test a field is no bare name`() = check(
        """
        record Point : Type 0 where
          x y : ℕ
        height : ℕ
        height = ⟦y
        """,
    )

    fun `test a projection of a value leads nowhere`() = check(
        """
        record Point : Type 0 where
          x y : ℕ
        height : Point → ℕ
        height p = p.⟦y
        """,
    )

    fun `test a name of a mutual block`() = check(
        """
        mutual
          depth_e : Even → ℕ
          depth_e e = ⟦depth_o e
          ⟪depth_o : Odd → ℕ
        """,
    )

    fun `test a name of a mutual block from outside`() = check(
        """
        mutual
          ⟪depth_e : Even → ℕ
          depth_o : Odd → ℕ
        total : Even → ℕ
        total = ⟦depth_e
        """,
    )

    fun `test a ruleset`() = check(
        """
        pub ruleset ⟪mine = (auto)
        easy : P
        easy = simp ⟦mine
        """,
    )

    fun `test an unknown name`() = check(
        """
        one : ℕ
        one = ⟦nothing
        """,
    )

    fun `test an escaped name`() = check(
        """
        ⟪«in» : ℕ
        two : ℕ
        two = suc ⟦«in»
        """,
    )

    // Operators

    fun `test an operator by its word`() = check(
        """
        ⟪◌+◌ : ℕ → ℕ → ℕ
        two : ℕ
        two = one ⟦+ one
        """,
    )

    fun `test an operator by its whole name`() = check(
        """
        ⟪◌+◌ : ℕ → ℕ → ℕ
        infixl 6 ⟦◌+◌
        """,
    )

    fun `test an operator of several words`() = check(
        """
        ⟪if◌then◌else◌ : Bool → ℕ → ℕ → ℕ
        pick : ℕ
        pick = ⟦if b ⟦then one ⟦else two
        """,
    )

    // Where blocks

    fun `test a where function`() = check(
        """
        vlast : Vec → ℕ
        vlast v = ⟦go v
          where
            ⟪go : Vec → ℕ
            go w = zero
        """,
    )

    fun `test a where function in its own clause`() = check(
        """
        vlast : Vec → ℕ
        vlast v = go v
          where
            ⟪go : Vec → ℕ
            ⟦go w = ⟦go w
        """,
    )

    fun `test a where function is not seen outside`() = check(
        """
        vlast : Vec → ℕ
        vlast v = go v
          where
            go : Vec → ℕ
        other : Vec → ℕ
        other = ⟦go
        """,
    )

    fun `test a where function hides the file's`() = check(
        """
        go : ℕ
        vlast : Vec → ℕ
        vlast v = ⟦go v
          where
            ⟪go : Vec → ℕ
        """,
    )

    fun `test the file's name from a where block`() = check(
        """
        ⟪one : ℕ
        vlast : Vec → ℕ
        vlast v = go v
          where
            go : Vec → ℕ
            go w = ⟦one
        """,
    )

    // Named blocks

    fun `test a name inside its named block`() = check(
        """
        mod Bag where
          ⟪card : ℕ
          twice : ℕ
          twice = ⟦card
        """,
    )

    fun `test a name behind its named block`() = check(
        """
        mod Bag where
          ⟪card : ℕ
        twice : ℕ
        twice = Bag.⟦card
        """,
    )

    fun `test a named block's name`() = check(
        """
        mod ⟪Bag where
          card : ℕ
        twice : ℕ
        twice = ⟦Bag.card
        """,
    )

    fun `test a named block keeps its names`() = check(
        """
        mod Bag where
          card : ℕ
        twice : ℕ
        twice = ⟦card
        """,
    )

    fun `test a line that brings a block's name`() = check(
        """
        mod Bag where
          ⟪card : ℕ
        from Bag use ⟦card
        twice : ℕ
        twice = ⟦card
        """,
    )

    fun `test the file's name from a named block`() = check(
        """
        ⟪one : ℕ
        mod Bag where
          card : ℕ
          card = ⟦one
        """,
    )

    fun `test a block of parameters is no module`() = check(
        """
        mod _ (A : Type 0) where
          ⟪first : A → A
        again : ℕ
        again = ⟦first
        """,
    )

    // Variables

    fun `test a clause's variable`() = check(
        """
        larger : ℕ → ℕ → ℕ
        larger ⟪x y = ⟦x
        """,
    )

    fun `test a clause's variable at its binder`() = check(
        """
        larger : ℕ → ℕ → ℕ
        larger ⟪⟦x y = x
        """,
    )

    fun `test a variable in a nested pattern`() = check(
        """
        data ℕ : Type 0 where
          zero : ℕ
          suc : ℕ → ℕ
        pred : ℕ → ℕ
        pred (suc ⟪n) = ⟦n
        """,
    )

    fun `test a variable hides nothing of another clause`() = check(
        """
        larger : ℕ → ℕ → ℕ
        larger x y = x
        other : ℕ
        other = ⟦x
        """,
    )

    fun `test a clause's variable hides the file's name`() = check(
        """
        x : ℕ
        larger : ℕ → ℕ
        larger ⟪x = ⟦x
        """,
    )

    fun `test a clause's variable in its where block`() = check(
        """
        vlast : Vec → ℕ
        vlast ⟪v = go
          where
            go : ℕ
            go = size ⟦v
        """,
    )

    fun `test a lambda's variable`() = check(
        """
        twice : ℕ → ℕ
        twice = λ ⟪n. add ⟦n ⟦n
        """,
    )

    fun `test a lambda's second variable`() = check(
        """
        pick : ℕ → ℕ → ℕ
        pick = λ a ⟪b → ⟦b
        """,
    )

    fun `test a lambda's typed variable`() = check(
        """
        twice : ℕ → ℕ
        twice = λ (⟪n : ℕ) → ⟦n
        """,
    )

    fun `test a lambda's variable ends with its brackets`() = check(
        """
        twice : ℕ → ℕ
        twice = add (λ n. n) ⟦n
        """,
    )

    fun `test an inner lambda hides the outer one`() = check(
        """
        f : ℕ → ℕ → ℕ
        f = λ n. λ ⟪n. ⟦n
        """,
    )

    fun `test a name of a telescope`() = check(
        """
        depth : {⟪n : ℕ} → Even ⟦n → ℕ
        """,
    )

    fun `test a second name of a telescope`() = check(
        """
        same : (a ⟪b : ℕ) → a ≡ ⟦b
        """,
    )

    fun `test an instance argument`() = check(
        """
        show : ⦃⟪inst : Show A⦄ → Text ⟦inst
        """,
    )

    fun `test a level name of a signature`() = check(
        """
        id {⟪ℓ} : (A : Type ⟦ℓ) → A → A
        """,
    )

    fun `test a record's parameter`() = check(
        """
        record Pair {ℓ} (⟪A : Type ℓ) : Type ℓ where
          first second : ⟦A
        """,
    )

    fun `test a record's level`() = check(
        """
        record Pair {⟪ℓ} (A : Type ⟦ℓ) : Type ⟦ℓ where
          first second : A
        """,
    )

    fun `test a named block's parameter`() = check(
        """
        mod proofs ⦃⟪target : Target⦄ where
          size : ℕ
          size = width ⟦target
        """,
    )

    fun `test a let`() = check(
        """
        four : ℕ
        four = let ⟪two = suc one in add ⟦two ⟦two
        """,
    )

    fun `test a variable of an arm`() = check(
        """
        data Sum : Type 0 where
          inl inr : ℕ → Sum
        get : Sum → ℕ
        get s = elim s [ inl ⟪way ↦ ⟦way | inr other ↦ other ]
        """,
    )

    fun `test a variable of the second arm`() = check(
        """
        data Sum : Type 0 where
          inl inr : ℕ → Sum
        get : Sum → ℕ
        get s = elim s [ inl way ↦ way | inr ⟪way ↦ ⟦way ]
        """,
    )

    fun `test an arm's variable ends with its arm`() = check(
        """
        data Sum : Type 0 where
          inl inr : ℕ → Sum
        get : Sum → ℕ
        get s = elim s [ inl way ↦ zero | inr other ↦ ⟦way ]
        """,
    )

    fun `test a constructor of an arm is no variable`() = check(
        """
        data Sum : Type 0 where
          ⟪inl inr : ℕ → Sum
        get : Sum → ℕ
        get s = elim s [ ⟦inl way ↦ way | inr other ↦ other ]
        """,
    )

    fun `test a variable in a clause's type is not the clause's`() = check(
        """
        depth : {n : ℕ} → ℕ
        depth = ⟦n
        """,
    )
}
