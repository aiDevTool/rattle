package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.lang.RattleFileType
import com.intellij.structuralsearch.MatchOptions
import com.intellij.structuralsearch.Matcher
import com.intellij.structuralsearch.plugin.replace.ReplaceOptions
import com.intellij.structuralsearch.plugin.replace.impl.Replacer
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Search Structurally and Replace Structurally over Rattle's code. */
class RattleStructuralSearchTest : BasePlatformTestCase() {
    private fun options(pattern: String): MatchOptions {
        val options = MatchOptions()
        options.setFileType(RattleFileType)
        options.fillSearchCriteria(pattern)
        return options
    }

    /** What a template finds in the code, each as its text on one line. */
    private fun find(pattern: String, code: String): List<String> =
        Matcher(project, options(pattern)).testFindMatches(code, false, RattleFileType, false)
            .map { it.matchImage.replace(Regex("\\s+"), " ") }

    private fun replace(pattern: String, replacement: String, code: String): String {
        val options = ReplaceOptions(options(pattern))
        options.replacement = replacement
        return Replacer.testReplace(code, pattern, replacement, options, project, false, false, RattleFileType, RattleFileType.language)
    }

    private val code = """
        struct Point { x: u8, y: u8 }

        fn first(items: Vec<u8>) -> u8
            requires { items.len > 0 }
        {
            let head = items.get(0).unwrap();
            let done = head == 3;
            if done == true { return 0; }
            head
        }

        fn second(limit: Option<u8>) -> u8 {
            limit.unwrap()
        }
    """.trimIndent()

    fun `test a call of a method by its name`() {
        assertEquals(listOf("items.get(0).unwrap()", "limit.unwrap()"), find("\$value\$.unwrap()", code))
    }

    fun `test a variable in an expression takes any expression`() {
        assertEquals(listOf("head == 3", "done == true"), find("\$left\$ == \$right\$", code))
        assertEquals(listOf("done == true"), find("\$left\$ == true", code))
    }

    fun `test a statement`() {
        assertEquals(listOf("let head = items.get(0).unwrap();", "let done = head == 3;"), find("let \$name\$ = \$value\$;", code))
    }

    fun `test an item with a variable for its name`() {
        assertEquals(listOf("struct Point { x: u8, y: u8 }"), find("struct \$Name\$ { '_fields* }", code))
        assertEquals(emptyList<String>(), find("struct \$Name\$ { \$field\$ }", code))
    }

    private val members = """
        struct P { x: u8 }
        impl Area for P {
            fn area(&self) -> u8 { 1 }
            fn two(&self) -> u8 { 2 }
        }
        impl P { const A: u8 = 1; }
        impl Empty for P {}
        trait Area { fn area(&self) -> u8; }
        mod inner { fn deep() {} struct Q; }
    """.trimIndent()

    fun `test a variable takes the members of an impl`() {
        assertEquals(
            listOf("impl Area for P { fn area(&self) -> u8 { 1 } fn two(&self) -> u8 { 2 } }", "impl Empty for P {}"),
            find("impl \$Trait\$ for \$Type\$ { '_members* }", members),
        )
        assertEquals(listOf("impl P { const A: u8 = 1; }"), find("impl \$Type\$ { \$member\$ }", members))
        assertEquals(listOf("impl Empty for P {}"), find("impl \$Trait\$ for \$Type\$ {}", members))
    }

    fun `test a variable takes the members around the one that is written`() {
        val found = find("impl \$Trait\$ for \$Type\$ { '_before* fn two('_parameters*) -> \$Result\$ { '_statements* } '_after* }", members)
        assertEquals(1, found.size)
        assertTrue(found[0], found[0].startsWith("impl Area for P"))
    }

    fun `test a variable takes the members of a trait and of a module`() {
        assertEquals(listOf("trait Area { fn area(&self) -> u8; }"), find("trait \$Name\$ { '_members* }", members))
        assertEquals(listOf("mod inner { fn deep() {} struct Q; }"), find("mod \$name\$ { '_items* }", members))
        assertEquals(emptyList<String>(), find("mod \$name\$ { \$item\$ }", members))
    }

    fun `test a field of a struct`() {
        assertEquals(listOf("struct P { x: u8 }"), find("struct \$Name\$ { \$field\$ }", members))
        assertEquals(listOf("struct P { x: u8 }"), find("struct \$Name\$ { \$field\$: u8 }", members))
        assertEquals(emptyList<String>(), find("struct \$Name\$ { \$field\$: u16 }", members))
    }

    fun `test a lone variable is an error in code and none in a template`() {
        for (template in listOf("impl \$T\$ { '_members* }", "struct \$Name\$ { '_fields* }", "mod \$m\$ { \$item\$ }")) {
            com.intellij.structuralsearch.Matcher.validate(project, options(template))
        }
        val file = myFixture.configureByText("a.rt", "impl P { _____members }\nstruct Q { _____fields }\n")
        assertEquals(2, com.intellij.psi.util.PsiTreeUtil.findChildrenOfType(file, com.intellij.psi.PsiErrorElement::class.java).size)
    }

    private val typed = """
        struct Point { x: u8, y: u8 }
        enum Option<T> { Some(T), None }
        fn f(small: u8, big: u64, maybe: Option<u8>, wide: Option<u64>, at: Point) {
            use_it(small);
            use_it(big);
            use_it(maybe);
            use_it(wide);
            use_it(at);
            use_it(at.x);
            use_it(unknown);
        }
    """.trimIndent()

    private fun findTyped(types: String, regex: Boolean = false, inverted: Boolean = false): List<String> {
        val options = options("use_it(\$value\$)")
        val constraint = options.getVariableConstraint("value") ?: options.addNewVariableConstraint("value")
        if (regex) constraint.setNameOfExprType(types) else constraint.setExpressionTypes(types)
        constraint.isInvertExprType = inverted
        return Matcher(project, options).testFindMatches(typed, false, RattleFileType, false).map { it.matchImage.replace(Regex("\\s+"), " ") }
    }

    fun `test a variable with the type of its expression`() {
        assertEquals(listOf("use_it(small)", "use_it(at.x)"), findTyped("u8"))
        assertEquals(listOf("use_it(small)", "use_it(big)", "use_it(at.x)"), findTyped("u8|u64"))
        assertEquals(listOf("use_it(at)"), findTyped("Point"))
    }

    fun `test a type by its name alone, with its arguments, and by a regular expression`() {
        assertEquals(listOf("use_it(maybe)", "use_it(wide)"), findTyped("Option"))
        assertEquals(listOf("use_it(wide)"), findTyped("Option< u64 >"))
        assertEquals(listOf("use_it(big)", "use_it(wide)"), findTyped(".*u64.*", regex = true))
    }

    fun `test a type that the expression must not have`() {
        // What has no known type is of no type, so it is not found either way.
        assertEquals(listOf("use_it(big)", "use_it(maybe)", "use_it(wide)", "use_it(at)"), findTyped("u8", inverted = true))
    }

    fun `test a variable takes several arguments`() {
        val calls = "fn f() { none(); one(1); two(1, 2); }\n"
        assertEquals(listOf("none()", "one(1)", "two(1, 2)"), find("\$function\$('_arguments*)", calls))
        assertEquals(listOf("one(1)"), find("\$function\$(\$argument\$)", calls))
        assertEquals(listOf("two(1, 2)"), find("\$function\$(\$first\$, \$second\$)", calls))
    }

    fun `test a function by its clause`() {
        val found = find("fn \$name\$('_parameters*) -> \$Result\$ requires { \$condition\$ } { '_statements* }", code)
        assertEquals(1, found.size)
        assertTrue(found[0], found[0].startsWith("fn first("))
    }

    fun `test a clause with its own text`() {
        val two = "fn a(x: u8) requires { x > 0 } {}\nfn b(x: u8) requires { x > 1 } {}\n"
        assertEquals(listOf("fn b(x: u8) requires { x > 1 } {}"), find("fn \$name\$(\$p\$) requires { x > 1 } {}", two))
    }

    fun `test the templates that the plugin offers find what they name`() {
        val all = code + "\nimpl Area for Point {\n    fn area(&self) -> u8 { loop { step(); } }\n}\n" +
            "trait Area { fn area(&self) -> u8; }\n" +
            "fn checked(x: u8) requires { x > 0 } { step(); }\n" +
            "fn bounded(x: u8) -> u8 requires { x > 0 } ensures { result > 0 } { x }\n"
        val profile = com.intellij.structuralsearch.StructuralSearchUtil.getProfileByFileType(RattleFileType)!!
        for (template in profile.predefinedTemplates) {
            val found = Matcher(project, template.matchOptions).testFindMatches(all, false, RattleFileType, false)
            assertTrue("'${template.name}' finds nothing", found.isNotEmpty())
            Matcher.validate(project, template.matchOptions)
        }
    }

    fun `test a plain name is found only as that name`() {
        assertEquals(listOf("head"), find("head", "fn f(head: u8, tail: u8) -> u8 { tail; head }\n").distinct())
    }

    fun `test replace of an expression`() {
        assertEquals(
            "fn f(limit: Option<u8>) -> u8 {\n    limit.expect(\"a limit\")\n}\n",
            replace("\$value\$.unwrap()", "\$value\$.expect(\"a limit\")", "fn f(limit: Option<u8>) -> u8 {\n    limit.unwrap()\n}\n"),
        )
    }

    fun `test replace of a comparison with true`() {
        assertEquals(
            "fn f(done: bool) -> u8 {\n    if done { 1 } else { 0 }\n}\n",
            replace("\$value\$ == true", "\$value\$", "fn f(done: bool) -> u8 {\n    if done == true { 1 } else { 0 }\n}\n"),
        )
    }
}
