package ai.dev.tools.rattle.macros

import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.types.RtTy
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** What the code means once its macros are run: the names that they declare, and the types of their calls. */
class RtMacroExpansionTest : BasePlatformTestCase() {
    private fun type(text: String, name: String = "it"): String {
        val file = myFixture.configureByText("lib.rt", text.trimIndent())
        val binding = PsiTreeUtil.collectElementsOfType(file, RtBindingPat::class.java).firstOrNull { it.name == name }
            ?: error("no variable '$name'")
        return RtTyping.typeOfBinding(binding).render()
    }

    /** What the name at the caret means. */
    private fun target(text: String): PsiElement? {
        myFixture.configureByText("lib.rt", text.trimIndent())
        val reference = myFixture.file.findReferenceAt(myFixture.caretOffset) ?: error("no reference at the caret")
        return (reference as? PsiPolyVariantReference)?.multiResolve(false)?.firstOrNull()?.element ?: reference.resolve()
    }

    fun `test an expression's type`() {
        assertEquals(
            "u16",
            type(
                """
                macro_rules! twice { (${'$'}e:expr) => { ${'$'}e + ${'$'}e }; }
                fn f(a: u16) { let it = twice!(a); }
                """,
            ),
        )
    }

    fun `test a name that the call passes sees the variables around the call`() {
        assertEquals(
            "u8",
            type(
                """
                macro_rules! same { (${'$'}a:ident) => { ${'$'}a }; }
                fn f(x: u8) { let it = same!(x); }
                """,
            ),
        )
    }

    // Hygiene: a variable is seen only by the names of its own mark.

    fun `test a name of the macro's rules does not see the variables around the call`() {
        assertEquals(
            RtTy.Unknown.render(),
            type(
                """
                macro_rules! other_one { () => { other }; }
                fn f(other: u8) { let it = other_one!(); }
                """,
            ),
        )
    }

    fun `test a macro of a body sees the variables above it`() {
        assertEquals(
            "u8",
            type(
                """
                fn f(other: u8) {
                    macro_rules! other_one { () => { other }; }
                    let it = other_one!();
                }
                """,
            ),
        )
    }

    fun `test a macro of a body does not see the variables below it`() {
        assertEquals(
            RtTy.Unknown.render(),
            type(
                """
                fn f() {
                    macro_rules! other_one { () => { other }; }
                    let other = 1u8;
                    let it = other_one!();
                }
                """,
            ),
        )
    }

    fun `test a variable that a statement's macro declares by a passed name`() {
        assertEquals(
            "u16",
            type(
                """
                macro_rules! declare { (${'$'}name:ident) => { let ${'$'}name = 1u16; }; }
                fn f() { declare!(x); let it = x; }
                """,
            ),
        )
    }

    fun `test a variable that a statement's macro declares by its own name stays its own`() {
        assertEquals(
            RtTy.Unknown.render(),
            type(
                """
                macro_rules! hidden { () => { let secret = 1u16; }; }
                fn f() { hidden!(); let it = secret; }
                """,
            ),
        )
    }

    fun `test the variable of the code is not hidden by the macro's own of the same name`() {
        assertEquals(
            "u8",
            type(
                """
                macro_rules! hidden { () => { let secret = 1u16; }; }
                fn f(secret: u8) { hidden!(); let it = secret; }
                """,
            ),
        )
    }

    // A macro in a pattern's place

    fun `test a variable of a pattern that a macro writes`() {
        assertEquals(
            "u16",
            type(
                """
                enum Maybe { Just(u16), Nothing }
                macro_rules! just { (${'$'}x:ident) => { Maybe::Just(${'$'}x) }; }
                fn f(m: Maybe) { if let just!(found) = m { let it = found; } }
                """,
            ),
        )
    }

    fun `test a pattern that a macro writes in an arm`() {
        assertEquals(
            "u16",
            type(
                """
                enum Maybe { Just(u16), Nothing }
                macro_rules! just { (${'$'}x:pat) => { Maybe::Just(${'$'}x) }; }
                fn f(m: Maybe) -> u16 { match m { just!(found) => { let it = found; it } Maybe::Nothing => 0 } }
                """,
            ),
        )
    }

    fun `test statements, of which the last is the value`() {
        assertEquals(
            "u32",
            type(
                """
                macro_rules! widened { (${'$'}e:expr) => { let wide = ${'$'}e as u32; wide }; }
                fn f(a: u8) { let it = widened!(a); }
                """,
            ),
        )
    }

    fun `test a macro that calls a macro`() {
        assertEquals(
            "u8",
            type(
                """
                macro_rules! inner { (${'$'}e:expr) => { ${'$'}e }; }
                macro_rules! outer { (${'$'}e:expr) => { inner!(${'$'}e) }; }
                fn f(a: u8) { let it = outer!(a); }
                """,
            ),
        )
    }

    fun `test a macro that calls itself ends`() {
        assertEquals(
            "<unknown>",
            type(
                """
                macro_rules! again { (${'$'}e:expr) => { again!(${'$'}e) }; }
                fn f(a: u8) { let it = again!(a); }
                """,
            ).let { if (it == "?" || it == "_" || it.contains("unknown")) "<unknown>" else it },
        )
    }

    fun `test a function that a macro declares`() {
        val found = target(
            """
            macro_rules! getter { (${'$'}n:ident) => { fn ${'$'}n() -> u8 { 1 } }; }
            getter!(one);
            fn f() { o<caret>ne(); }
            """,
        )
        assertTrue(found is RtFunction)
        assertEquals("one", (found as RtNamedElement).name)
        // It is shown at its name among the call's arguments.
        assertEquals("one", found.navigationElement.text)
        assertEquals("getter!(one);", found.navigationElement.parent.parent.text)
    }

    fun `test a function whose name the macro's rules wrote is shown at the call`() {
        val found = target(
            """
            macro_rules! getter { () => { fn one() -> u8 { 1 } }; }
            getter!();
            fn f() { o<caret>ne(); }
            """,
        )
        assertEquals("getter!();", found!!.navigationElement.text)
    }

    fun `test the type of a function that a macro declares`() {
        assertEquals(
            "u64",
            type(
                """
                macro_rules! getter { (${'$'}n:ident, ${'$'}t:ty) => { fn ${'$'}n() -> ${'$'}t { loop {} } }; }
                getter!(one, u64);
                fn f() { let it = one(); }
                """,
            ),
        )
    }

    fun `test a method of an impl that a macro writes`() {
        assertEquals(
            "u16",
            type(
                """
                struct Meter(u16);
                macro_rules! unwrapping { (${'$'}(${'$'}t:ident => ${'$'}inner:ty),*) => { ${'$'}(impl ${'$'}t { fn get(&self) -> ${'$'}inner { self.0 } })* }; }
                unwrapping!(Meter => u16);
                fn f(m: Meter) { let it = m.get(); }
                """,
            ),
        )
    }

    fun `test a method that a macro writes inside an impl`() {
        assertEquals(
            "bool",
            type(
                """
                struct Flags(u8);
                macro_rules! flag { (${'$'}n:ident, ${'$'}bit:literal) => { fn ${'$'}n(&self) -> bool { self.0 & ${'$'}bit != 0 } }; }
                impl Flags {
                    flag!(is_open, 1);
                    flag!(is_full, 2);
                }
                fn f(flags: Flags) { let it = flags.is_full(); }
                """,
            ),
        )
    }

    fun `test methods of a primitive type that a macro writes`() {
        assertEquals(
            "u16",
            type(
                """
                macro_rules! integers { (${'$'}(${'$'}t:ident)*) => { ${'$'}(impl ${'$'}t { fn doubled(self) -> ${'$'}t { self * 2 } })* }; }
                integers!(u8 u16 u32);
                fn f(a: u16) { let it = a.doubled(); }
                """,
            ),
        )
    }

    fun `test a struct that a macro declares`() {
        assertEquals(
            "Pair",
            type(
                """
                macro_rules! record { (${'$'}n:ident { ${'$'}(${'$'}f:ident: ${'$'}t:ty),* }) => { struct ${'$'}n { ${'$'}(${'$'}f: ${'$'}t),* } impl ${'$'}n { fn new() -> ${'$'}n { loop {} } } }; }
                record!(Pair { left: u8, right: u8 });
                fn f() { let it = Pair::new(); }
                """,
            ),
        )
    }

    fun `test a type that a macro stands for`() {
        assertEquals(
            "u32",
            type(
                """
                macro_rules! word { () => { u32 }; }
                fn make() -> word!() { 0 }
                fn f() { let it = make(); }
                """,
            ),
        )
    }

    fun `test a name in an expansion means what it would at the call`() {
        val file = myFixture.configureByText(
            "lib.rt",
            """
            macro_rules! call { (${'$'}f:ident) => { ${'$'}f() }; }
            fn helper() -> u8 { 1 }
            fn f() { let it = call!(helper); }
            """.trimIndent(),
        )
        val call = PsiTreeUtil.collectElements(file) { it.node.elementType === RtElementTypes.MACRO_EXPR }.single()
        val expansion = RtMacroExpansions.of(call) ?: error("no expansion")
        assertEquals("helper()", expansion.text)
        val name = expansion.file.findElementAt(expansion.file.text.indexOf("helper"))!!
        assertEquals(file.text.indexOf("helper);"), expansion.originOf(name.textOffset))
        assertEquals(-1, expansion.originOf(name.textOffset + "helper".length))
    }

    fun `test a call of no macro of the code has no expansion`() {
        val file = myFixture.configureByText("lib.rt", "fn f() { let it = unknown!(1); }")
        val call = PsiTreeUtil.collectElements(file) { it.node.elementType === RtElementTypes.MACRO_EXPR }.single()
        assertNull(RtMacroExpansions.of(call))
    }

    // Names among a call's arguments and in a macro's rules

    fun `test a name among the arguments means what the expansion makes of it`() {
        val target = target(
            """
            fn helper() -> u8 { 1 }
            macro_rules! call { (do ${'$'}f:ident) => { ${'$'}f() }; }
            fn f() { let it = call!(do hel<caret>per); }
            """,
        )
        assertEquals("helper", (target as? RtFunction)?.name)
        assertTrue(target!!.isPhysical)
    }

    fun `test a name among the arguments that the macro declares`() {
        val target = target(
            """
            macro_rules! make { (fn ${'$'}n:ident) => { fn ${'$'}n() -> u8 { 1 } }; }
            make!(fn ma<caret>de);
            fn f() -> u8 { made() }
            """,
        )
        assertEquals("made", (target as? RtFunction)?.name)
        // It is shown where its name is written, among the call's arguments.
        val shown = target!!.navigationElement
        assertEquals("made", shown.text)
        assertTrue(shown.isPhysical)
    }

    fun `test a name in a macro's rules means what it does where the macro is`() {
        val target = target(
            """
            fn helper() -> u8 { 1 }
            macro_rules! direct { () => { hel<caret>per() }; }
            """,
        )
        assertEquals("helper", (target as? RtFunction)?.name)
    }

    fun `test a path in a macro's rules`() {
        val target = target(
            """
            mod tools { pub fn helper() -> u8 { 1 } }
            macro_rules! direct { () => { ${'$'}crate::tools::hel<caret>per() }; }
            """,
        )
        assertEquals("helper", (target as? RtFunction)?.name)
    }

    fun `test a macro's variable and what it matches refer to nothing`() {
        myFixture.configureByText("lib.rt", "fn item() {}\nmacro_rules! m { (${'$'}item:ident) => { ${'$'}it<caret>em }; }\n")
        assertNull(myFixture.file.findReferenceAt(myFixture.caretOffset)?.resolve())
        myFixture.configureByText("lib.rt", "fn item() {}\nmacro_rules! m { (it<caret>em) => { 1 }; }\n")
        assertNull(myFixture.file.findReferenceAt(myFixture.caretOffset))
    }

    fun `test usages in arguments and in rules are found`() {
        myFixture.configureByText(
            "lib.rt",
            """
            fn hel<caret>per() -> u8 { 1 }
            macro_rules! call { (do ${'$'}f:ident) => { ${'$'}f() }; }
            macro_rules! direct { () => { helper() }; }
            fn f() -> u8 { call!(do helper) + direct!() + helper() }
            """.trimIndent(),
        )
        val usages = myFixture.findUsages(myFixture.elementAtCaret)
        assertEquals(3, usages.size)
    }

    fun `test a rename reaches arguments and rules`() {
        myFixture.configureByText(
            "lib.rt",
            """
            fn hel<caret>per() -> u8 { 1 }
            macro_rules! call { (do ${'$'}f:ident) => { ${'$'}f() }; }
            macro_rules! direct { () => { helper() }; }
            fn f() -> u8 { call!(do helper) + direct!() + helper() }
            """.trimIndent(),
        )
        myFixture.renameElementAtCaret("assistant")
        myFixture.checkResult(
            """
            fn assistant() -> u8 { 1 }
            macro_rules! call { (do ${'$'}f:ident) => { ${'$'}f() }; }
            macro_rules! direct { () => { assistant() }; }
            fn f() -> u8 { call!(do assistant) + direct!() + assistant() }
            """.trimIndent(),
        )
    }

    fun `test a macro that a macro writes`() {
        val found = target(
            """
            macro_rules! maker { (${'$'}n:ident) => { macro_rules! ${'$'}n { () => { fn made() -> u8 { 1 } }; } }; }
            maker!(inner);
            inner!();
            fn f() { ma<caret>de(); }
            """,
        )
        assertTrue(found is RtFunction)
        assertEquals("inner!();", found!!.navigationElement.text)
    }

    // An impl that a macro of one file writes at its call in another is found from a third

    private fun threeFiles(macros: String, calls: String, user: String): PsiElement? {
        myFixture.addFileToProject("macros.rt", macros.trimIndent())
        myFixture.addFileToProject("calls.rt", calls.trimIndent())
        myFixture.configureByText("lib.rt", "mod macros;\nmod calls;\n" + user.trimIndent())
        val reference = myFixture.file.findReferenceAt(myFixture.caretOffset) ?: error("no reference at the caret")
        return (reference as? PsiPolyVariantReference)?.multiResolve(false)?.firstOrNull()?.element ?: reference.resolve()
    }

    fun `test a method of a primitive type from a macro of another file, by the type in the call`() {
        val found = threeFiles(
            "macro_rules! sized { (${'$'}t:ty) => { impl ${'$'}t { fn size(&self) -> u8 { 1 } } }; }",
            "sized!(u16);",
            "fn f(x: u16) { x.si<caret>ze(); }",
        )
        assertTrue(found is RtFunction)
    }

    fun `test a method of a type from a macro of another file, by the type in the rule`() {
        val found = threeFiles(
            "pub struct Card { rank: u8 }\nmacro_rules! ranked { () => { impl Card { fn rank(&self) -> u8 { self.rank } } }; }",
            "use crate::macros::Card;\nranked!();",
            "use crate::macros::Card;\nfn f(card: Card) { card.ra<caret>nk(); }",
        )
        assertTrue(found is RtFunction)
    }

    fun `test the impls of a trait from a macro of another file`() {
        myFixture.addFileToProject("macros.rt", "pub trait Sized2 { fn size(&self) -> u8; }\nmacro_rules! sized { (${'$'}t:ty) => { impl Sized2 for ${'$'}t { fn size(&self) -> u8 { 1 } } }; }")
        myFixture.addFileToProject("calls.rt", "use crate::macros::Sized2;\nsized!(u16);\nsized!(u32);")
        myFixture.configureByText("lib.rt", "mod macros;\nmod calls;\n")
        val file = myFixture.findFileInTempDir("macros.rt").let { com.intellij.psi.PsiManager.getInstance(project).findFile(it)!! }
        val trait = PsiTreeUtil.findChildOfType(file, ai.dev.tools.rattle.psi.RtTraitItem::class.java)!!
        assertEquals(2, ai.dev.tools.rattle.resolve.RtImpls.ofTrait(trait).size)
    }

    fun `test a derive of a macro of another file`() {
        val found = threeFiles(
            "macro_rules! Named { derive() (pub struct ${'$'}name:ident;) => { impl ${'$'}name { fn name(&self) -> u8 { 1 } } }; }",
            "#[derive(Named)]\npub struct Unit;",
            "use crate::calls::Unit;\nfn f(unit: Unit) { unit.na<caret>me(); }",
        )
        assertTrue(found is RtFunction)
    }

    fun `test a method from a macro that a rule of another macro calls`() {
        val found = threeFiles(
            """
            pub struct Card { rank: u8 }
            macro_rules! ranked { () => { impl Card { fn rank(&self) -> u8 { self.rank } } }; }
            macro_rules! all { () => { ranked!(); }; }
            macro_rules! everything { () => { all!(); }; }
            """,
            "use crate::macros::Card;\neverything!();",
            "use crate::macros::Card;\nfn f(card: Card) { card.ra<caret>nk(); }",
        )
        assertTrue(found is RtFunction)
    }

    fun `test a method from a macro that gets the type from a rule of another macro`() {
        val found = threeFiles(
            """
            pub struct Card { rank: u8 }
            macro_rules! ranked { (${'$'}t:ty) => { impl ${'$'}t { fn rank(&self) -> u8 { 1 } } }; }
            macro_rules! cards { () => { ranked!(Card); }; }
            """,
            "use crate::macros::Card;\ncards!();",
            "use crate::macros::Card;\nfn f(card: Card) { card.ra<caret>nk(); }",
        )
        assertTrue(found is RtFunction)
    }

    fun `test macros that call each other and write no impl`() {
        val found = threeFiles(
            """
            pub struct Card { rank: u8 }
            impl Card { pub fn rank(&self) -> u8 { self.rank } }
            macro_rules! ping { () => { pong!(Card); }; }
            macro_rules! pong { (${'$'}t:ty) => { ping!(); }; }
            """,
            "fn g() {}",
            "use crate::macros::Card;\nfn f(card: Card) { card.ra<caret>nk(); }",
        )
        assertTrue(found is RtFunction)
    }

    fun `test a macro that a macro of another file writes`() {
        myFixture.addFileToProject(
            "makers.rt",
            "macro_rules! maker { (${'$'}n:ident) => { macro_rules! ${'$'}n { () => { fn made() -> u8 { 1 } }; } }; }\nmaker!(inner);\n",
        )
        myFixture.configureByText("lib.rt", "mod makers;\ninner!();\nfn f() { ma<caret>de(); }")
        val found = myFixture.file.findReferenceAt(myFixture.caretOffset)?.resolve()
        assertTrue(found is RtFunction)
    }

    fun `test a derive runs its macro's rule`() {
        val found = target(
            """
            macro_rules! Named {
                derive() (struct ${'$'}name:ident { ${'$'}(${'$'}field:ident: ${'$'}type:ty,)* }) => {
                    impl ${'$'}name { fn name(&self) -> u8 { 1 } }
                };
            }
            #[derive(Named)]
            struct Point { x: u8, ghost small: { x < 9 }, y: u8, }
            fn f(p: Point) { p.na<caret>me(); }
            """,
        )
        assertTrue(found is RtFunction)
        assertEquals("Named", found!!.navigationElement.text)
    }

    fun `test a derive's function is a name of the module`() {
        val found = target(
            """
            macro_rules! Counted { derive() (struct ${'$'}name:ident;) => { fn count() -> u8 { 1 } }; }
            #[derive(Clone, Counted)]
            struct Unit;
            fn f() { co<caret>unt(); }
            """,
        )
        assertTrue(found is RtFunction)
    }

    fun `test a derive whose rule does not fit adds nothing`() {
        myFixture.configureByText(
            "lib.rt",
            "macro_rules! Counted { derive() (enum ${'$'}name:ident {}) => { fn count() {} }; }\n#[derive(Counted)]\nstruct Unit;\nfn f() { co<caret>unt(); }",
        )
        assertNull(myFixture.file.findReferenceAt(myFixture.caretOffset)?.resolve())
    }

    private val show = "macro_rules! show { (${'$'}template:expr ${'$'}(, ${'$'}argument:expr)* ${'$'}(,)?) => { builtin # format_args ${'$'}crate::fmt }; }\n" +
        "macro_rules! say { (${'$'}(${'$'}input:tt)*) => { show!(${'$'}(${'$'}input)*) }; }\n"

    fun `test a name in a format string`() {
        val found = target(show + "fn f(count: u8) { show!(\"{co<caret>unt} of {0:?}\", 1); }")
        assertTrue(found is RtBindingPat)
        assertEquals("count", (found as RtNamedElement).name)
    }

    fun `test a name in a format string that another macro passes on`() {
        val found = target(show + "fn f(count: u8) { say!(\"{co<caret>unt:>4}\"); }")
        assertTrue(found is RtBindingPat)
    }

    fun `test a format's arguments are the code's`() {
        assertTrue(target(show + "fn f(count: u8) { show!(\"{} of {n}\", count, n = cou<caret>nt + 1); }") is RtBindingPat)
        assertTrue(target(show + "fn f(count: u8) { say!(\"{}\", cou<caret>nt); }") is RtBindingPat)
    }

    fun `test usages in format strings are found and renamed`() {
        myFixture.configureByText("lib.rt", show + "fn f(cou<caret>nt: u8) { show!(\"{count} of {count:?} {{count}}\"); say!(\"{count}\"); }")
        assertEquals(3, myFixture.findUsages(myFixture.elementAtCaret).size)
        myFixture.renameElementAtCaret("total")
        myFixture.checkResult(show + "fn f(total: u8) { show!(\"{total} of {total:?} {{count}}\"); say!(\"{total}\"); }")
    }

    fun `test the type of a built-in macro's call`() {
        assertEquals("u32", type("macro_rules! line { () => { builtin # line }; }\nfn f() { let it = line!(); }"))
        assertEquals("bool", type("macro_rules! cfg { (${'$'}c:meta) => { builtin # cfg }; }\nfn f() { let it = cfg!(test); }"))
    }
}
