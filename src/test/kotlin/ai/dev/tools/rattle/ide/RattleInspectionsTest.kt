package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.inspections.AnttAsciiSignInspection
import ai.dev.tools.rattle.ide.inspections.RattleClauseLayoutInspection
import ai.dev.tools.rattle.ide.inspections.RattleDuplicateNameInspection
import ai.dev.tools.rattle.ide.inspections.RattleImplClauseInspection
import ai.dev.tools.rattle.ide.inspections.RattleMissingFeatureInspection
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** The inspections of Rattle and AnTT, and their quick-fixes. */
class RattleInspectionsTest : BasePlatformTestCase() {
    /** [text] marks what is reported, as `<error descr="..">..</error>` or `<warning ..>`. */
    private fun check(tool: LocalInspectionTool, name: String, text: String) {
        myFixture.enableInspections(tool)
        myFixture.configureByText(name, text)
        myFixture.checkHighlighting(true, false, false)
    }

    private fun fix(tool: LocalInspectionTool, name: String, hint: String, before: String, after: String) {
        myFixture.enableInspections(tool)
        myFixture.configureByText(name, before)
        val fixes = myFixture.getAllQuickFixes().filter { it.text == hint }
        assertTrue("No fix '$hint' among ${myFixture.getAllQuickFixes().map { it.text }}", fixes.isNotEmpty())
        myFixture.launchAction(fixes.first())
        myFixture.checkResult(after)
    }

    // ASCII signs

    private fun sign(written: String, sign: String) = "<warning descr=\"AnTT reads '$written' as a name; its sign is '$sign'\">$written</warning>"

    fun `test an ASCII arrow in AnTT`() = check(
        AnttAsciiSignInspection(), "A.antt",
        "twice : ℕ ${sign("->", "→")} ℕ\ntwice n = n\n",
    )

    fun `test other ASCII signs in AnTT`() = check(
        AnttAsciiSignInspection(), "A.antt",
        "f : (a b : ℕ) → a ${sign("<=", "≤")} b → b ${sign(">=", "≥")} a\nf a b h = h\n" +
            "g = elim x [ inl a ${sign("|->", "↦")} a | inr b ${sign("=>", "↦")} b ]\n" +
            "h : a ${sign("/=", "≢")} b\nk = x ${sign("::", "∷")} xs\n",
    )

    fun `test the signs themselves are fine`() = check(
        AnttAsciiSignInspection(), "A.antt",
        "twice : ℕ → ℕ\ntwice n = n\nf : a ≤ b → b ≥ a\ng = elim x [ inl a ↦ a | inr b ↦ b ]\n",
    )

    fun `test names that only hold such signs are fine`() = check(
        AnttAsciiSignInspection(), "A.antt",
        "f = a->b\ng = x >>= y\nh = a == b\nk = a-->b\n",
    )

    fun `test an ASCII sign in a comment or a text is fine`() = check(
        AnttAsciiSignInspection(), "A.antt",
        "-- a -> b\nf = \"a -> b\"\n{- a <= b -}\n",
    )

    fun `test an ASCII arrow in a clause`() = check(
        AnttAsciiSignInspection(), "lib.rt",
        "fn f(a: u8) -> u8\n    ensures { a ≡ 1 ${sign("->", "→")} result ${sign("<=", "≤")} 2 }\n{\n    a\n}",
    )

    fun `test Rattle's own arrows are fine`() = check(
        AnttAsciiSignInspection(), "lib.rt",
        "fn f(a: u8) -> u8 {\n    match a {\n        1 => 2,\n        _ => if a <= 3 { 0 } else { 1 },\n    }\n}",
    )

    fun `test an ASCII sign in a ghost import`() = check(
        AnttAsciiSignInspection(), "lib.rt",
        "ghost { from native.List use length };\nfn f()\n    ensures { ⊤ }\n{\n}",
    )

    fun `test the arrow is replaced in AnTT`() = fix(
        AnttAsciiSignInspection(), "A.antt", "Replace with '→'",
        "twice : ℕ -<caret>> ℕ\n", "twice : ℕ → ℕ\n",
    )

    fun `test the arrow is replaced in a clause`() = fix(
        AnttAsciiSignInspection(), "lib.rt", "Replace with '→'",
        "fn f(a: u8)\n    ensures { a ≡ 1 -<caret>> ⊤ }\n{\n}",
        "fn f(a: u8)\n    ensures { a ≡ 1 → ⊤ }\n{\n}",
    )

    fun `test of two signs in a clause the one at the caret is replaced`() = fix(
        AnttAsciiSignInspection(), "lib.rt", "Replace with '≤'",
        "fn f(a: u8)\n    ensures { a -> a <<caret>= 2 }\n{\n}",
        "fn f(a: u8)\n    ensures { a -> a ≤ 2 }\n{\n}",
    )

    fun `test the signs have one spelling each`() {
        for ((written, sign) in AnttAsciiSignInspection.SIGNS) {
            assertTrue(written, written.all { it.code < 128 })
            assertEquals(sign, 1, sign.codePointCount(0, sign.length))
        }
    }

    // A clause's layout

    private val beside = "A clause of several lines has to start below its '{'"

    fun `test a clause that starts beside its brace`() = check(
        RattleClauseLayoutInspection(), "lib.rt",
        "fn f(a: u8) -> u8\n    ensures { <error descr=\"$beside\">result ≡ a</error>\n        → ⊤ }\n{\n    a\n}",
    )

    fun `test a clause that starts below its brace is fine`() = check(
        RattleClauseLayoutInspection(), "lib.rt",
        "fn f(a: u8) -> u8\n    ensures {\n        result ≡ a\n          → ⊤\n    }\n{\n    a\n}",
    )

    fun `test a clause of one line is fine`() = check(
        RattleClauseLayoutInspection(), "lib.rt",
        "fn f(a: u8) -> u8\n    ensures { result ≡ a }\n    requires { ⊤ }\n{\n    a\n}",
    )

    fun `test a clause whose brace closes on the next line is fine`() = check(
        RattleClauseLayoutInspection(), "lib.rt",
        "fn f(a: u8) -> u8\n    ensures { result ≡ a\n    }\n{\n    a\n}",
    )

    fun `test a ghost import of several lines is fine`() = check(
        RattleClauseLayoutInspection(), "lib.rt",
        "ghost { from native.List use length,\n    map };\n",
    )

    fun `test the clause's first line moves below the brace`() = fix(
        RattleClauseLayoutInspection(), "lib.rt", "Move the text below the brace",
        "fn f(a: u8) -> u8\n    ensures { result<caret> ≡ a\n        → ⊤\n    }\n{\n    a\n}",
        "fn f(a: u8) -> u8\n    ensures {\n        result ≡ a\n        → ⊤\n    }\n{\n    a\n}",
    )

    fun `test the first line of a clause`() {
        assertNull(RattleClauseLayoutInspection.firstLine(" a ≡ b "))
        assertNull(RattleClauseLayoutInspection.firstLine("\n    a ≡ b\n"))
        assertNull(RattleClauseLayoutInspection.firstLine(" a ≡ b\n  "))
        assertEquals("a ≡ b", RattleClauseLayoutInspection.firstLine(" a ≡ b  \n  → c ")!!.substring(" a ≡ b  \n  → c "))
    }

    // Not in Rattle

    fun `test static mut`() = check(
        RattleMissingFeatureInspection(), "lib.rt",
        "static <error descr=\"Rattle has no 'static mut'\">mut</error> COUNT: u32 = 0;\nstatic LIMIT: u32 = 9;\n",
    )

    fun `test a static in an extern block`() = check(
        RattleMissingFeatureInspection(), "lib.rt",
        "extern \"C\" {\n    <error descr=\"Rattle refuses a static in an 'extern' block\">static</error> errno: i32;\n    fn close(fd: i32) -> i32;\n}\n",
    )

    fun `test asm and include_bytes`() = check(
        RattleMissingFeatureInspection(), "lib.rt",
        "const DATA: &[u8] = <error descr=\"Rattle has no 'include_bytes!'\">include_bytes</error>!(\"a.bin\");\n" +
            "fn f() {\n    <error descr=\"Rattle has no 'asm!'\">asm</error>!(\"nop\");\n    println!(\"a\");\n}\n",
    )

    fun `test a function named asm is fine`() = check(
        RattleMissingFeatureInspection(), "lib.rt",
        "fn asm() {}\nfn f() {\n    asm();\n    let include_bytes = 1;\n}\n",
    )

    fun `test extern system`() = check(
        RattleMissingFeatureInspection(), "lib.rt",
        "extern <error descr=\"Rattle refuses 'extern \\\"system\\\"'\">\"system\"</error> {\n    fn a();\n}\nextern \"C\" {\n    fn b();\n}\n",
    )

    fun `test link`() = check(
        RattleMissingFeatureInspection(), "lib.rt",
        "<error descr=\"Rattle refuses '#[link]'\">#[link(name = \"m\")]</error>\nextern \"C\" {\n    fn sin(x: f64) -> f64;\n}\n",
    )

    fun `test repr`() = check(
        RattleMissingFeatureInspection(), "lib.rt",
        "<error descr=\"Rattle has no 'repr(packed)'\">#[repr(packed)]</error>\nstruct A {\n    a: u8,\n}\n" +
            "<error descr=\"Rattle has no 'repr(C)' on an enum\">#[repr(C)]</error>\nenum B {\n    One,\n}\n" +
            "<error descr=\"Rattle has no 'repr(u128)' on an enum\">#[repr(u128)]</error>\nenum C {\n    One,\n}\n" +
            "#[repr(C)]\nstruct D {\n    a: u8,\n}\n#[repr(u8)]\nenum E {\n    One,\n}\n",
    )

    // An impl's clauses

    fun `test an impl of a trait adds clauses`() = check(
        RattleImplClauseInspection(), "lib.rt",
        "trait Area {\n    fn area(&self) -> u8\n        ensures { result ≡ 1 };\n}\n" +
            "impl Area for Square {\n    fn area(&self) -> u8\n" +
            "        <error descr=\"An impl can't add clauses: put 'ensures' on the trait's method\">ensures</error> { result ≡ 1 }\n" +
            "        <error descr=\"An impl can't add clauses: put 'requires' on the trait's method\">requires</error> { ⊤ }\n    {\n        1\n    }\n}\n",
    )

    fun `test an impl of a type may have clauses`() = check(
        RattleImplClauseInspection(), "lib.rt",
        "impl Square {\n    fn area(&self) -> u8\n        ensures { result ≡ 1 }\n    {\n        1\n    }\n}\n",
    )

    fun `test an impl of a trait may say when it panics`() = check(
        RattleImplClauseInspection(), "lib.rt",
        "impl Area for Square {\n    fn area(&self) -> u8\n        panics_only_if { ⊥ }\n    {\n        1\n    }\n}\n",
    )

    // Second declarations

    private fun second(what: String, name: String) = "<error descr=\"A second $what named '$name'\">$name</error>"

    fun `test two parameters of one name`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "fn f(a: u8, b: u8, ${second("parameter", "a")}: u8) {}\nfn g(a: u8, (b, c): (u8, u8), _: u8, _: u8) {}\n",
    )

    fun `test a parameter in a pattern`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "fn f(a: u8, (b, ${second("parameter", "a")}): (u8, u8)) {}\n",
    )

    fun `test two fields of one name`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "struct Point {\n    x: u8,\n    y: u8,\n    ${second("field", "x")}: u16,\n}\n",
    )

    fun `test two variants of one name`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "enum Flow {\n    Stop,\n    Go { speed: u8, ${second("field", "speed")}: u8 },\n    ${second("variant", "Stop")},\n}\n",
    )

    fun `test two type parameters of one name`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "fn f<T, U, ${second("parameter", "T")}>(a: T, b: U) {}\nstruct S<'a, 'b, A, ${second("parameter", "A")}> {\n    a: &'a A,\n}\n",
    )

    fun `test two clauses of one name`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "fn f(a: u8) -> u8\n    requires small { a < 9 }\n    ensures small { result < 9 }\n" +
            "    ensures same { result ≡ a }\n    ensures ${second("clause", "same")} { a ≡ result }\n    ensures { ⊤ }\n    ensures { ⊤ }\n{\n    a\n}\n",
    )

    fun `test two items of one name`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "fn f() {}\nstruct A;\nfn ${second("item", "f")}() {}\nenum ${second("item", "A")} {}\nconst g: u8 = 1;\n",
    )

    fun `test a type and a value of one name are fine`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "fn area() {}\nmod area {}\nstruct Limit;\nconst limit: u8 = 1;\n",
    )

    fun `test items under conditions are fine`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "#[cfg(unix)]\nfn f() {}\n#[cfg(windows)]\nfn f() {}\n",
    )

    fun `test items of two modules are fine`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "mod a {\n    pub fn f() {}\n}\nmod b {\n    pub fn f() {}\n}\nfn f() {}\n",
    )

    fun `test methods of one impl`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "impl A {\n    fn get(&self) {}\n    fn ${second("item", "get")}(&self) {}\n}\nimpl B {\n    fn get(&self) {}\n}\n",
    )

    fun `test two lets of one name are fine`() = check(
        RattleDuplicateNameInspection(), "lib.rt",
        "fn f() {\n    let a = 1;\n    let a = 2;\n}\n",
    )

    // Forbidden characters

    fun `test a forbidden character is reported wherever it is`() {
        myFixture.enableInspections(ai.dev.tools.rattle.ide.inspections.RattleForbiddenCharacterInspection())
        val mark = "<error descr=\"The character U+202E (a mark that turns the text's direction) may not be in a file of Rattle\">\u202E</error>"
        val space = "<error descr=\"The character U+200B (a space with no width) may not be in a file of Rattle\">\u200B</error>"
        val control = "<error descr=\"The character U+0007 (a control) may not be in a file of Rattle\">\u0007</error>"
        myFixture.configureByText("lib.rt", "// a note$mark\nfn f() {\n\tlet text = \"a${space}b$control\";\n}\n")
        myFixture.checkHighlighting(true, false, true)
    }

    fun `test the forbidden characters are removed`() {
        myFixture.enableInspections(ai.dev.tools.rattle.ide.inspections.RattleForbiddenCharacterInspection())
        myFixture.configureByText("lib.rt", "// a note\u202E\nfn f() {\u2028    let text = \"a\u200Bb\";\n}\n")
        myFixture.launchAction(myFixture.getAllQuickFixes().first { it.familyName == "Remove the forbidden characters of the file" })
        myFixture.checkResult("// a note\nfn f() {\n    let text = \"ab\";\n}\n")
    }

    fun `test usual text has no forbidden character`() {
        myFixture.enableInspections(ai.dev.tools.rattle.ide.inspections.RattleForbiddenCharacterInspection())
        myFixture.configureByText("lib.rt", "// «data» ≡ ℕ → λ, עברית, 日本語\nfn f() {\n\tlet text = \"é\";\n}\n")
        myFixture.checkHighlighting(true, false, true)
    }
}
