package ai.dev.tools.rattle.macros

import ai.dev.tools.rattle.lang.RattleSharedBundle
import ai.dev.tools.rattle.lexer.RattleLexer
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.parser.RattleParserDefinition
import ai.dev.tools.rattle.parser.RtParsing
import ai.dev.tools.rattle.parser.alternative
import ai.dev.tools.rattle.parser.expression
import ai.dev.tools.rattle.parser.path
import ai.dev.tools.rattle.parser.pattern
import ai.dev.tools.rattle.parser.type
import com.intellij.lang.PsiBuilderFactory
import com.intellij.psi.tree.IElementType
import java.util.IdentityHashMap

/** A token, or all from a bracket to the one that closes it. */
sealed class RtTokenTree

/**
 * A token. [gap] says what was before it: nothing, a space or a line break. [origin] is where it is in the
 * text of the call, and -1 for a token of the macro's own rules.
 */
class RtToken(val type: IElementType, val text: String, val gap: Int, val origin: Int) : RtTokenTree() {
    override fun toString(): String = text
}

class RtTokenGroup(val open: RtToken, val children: List<RtTokenTree>, val close: RtToken) : RtTokenTree() {
    override fun toString(): String = open.text + children.joinToString(" ") + close.text
}

object RtMacroTokens {
    const val NO_GAP = 0
    const val SPACE = 1
    const val LINE = 2

    private val CLOSERS = mapOf("(" to ")", "[" to "]", "{" to "}")

    /** The trees of a text, or null if its brackets don't pair. Comments are left out. */
    fun read(text: CharSequence, base: Int = -1): List<RtTokenTree>? {
        val lexer = RattleLexer()
        lexer.start(text, 0, text.length, 0)
        val stack = ArrayList<Pair<RtToken?, ArrayList<RtTokenTree>>>()
        stack += null to ArrayList()
        var gap = NO_GAP
        while (true) {
            val type = lexer.tokenType ?: break
            val start = lexer.tokenStart
            val spelling = text.subSequence(start, lexer.tokenEnd).toString()
            lexer.advance()
            if (type === RtTokens.WHITE_SPACE || RtTokens.COMMENTS.contains(type)) {
                gap = maxOf(gap, if (spelling.contains('\n')) LINE else SPACE)
                continue
            }
            val token = RtToken(type, spelling, gap, if (base < 0) -1 else base + start)
            gap = NO_GAP
            when (spelling) {
                "(", "[", "{" -> stack += token to ArrayList()
                ")", "]", "}" -> {
                    val (open, children) = stack.removeAt(stack.size - 1)
                    if (open == null || CLOSERS[open.text] != spelling) return null
                    stack.last().second += RtTokenGroup(open, children, token)
                }
                else -> stack.last().second += token
            }
        }
        return if (stack.size == 1) stack[0].second else null
    }

    /** The tokens of a text, whose brackets need not pair. */
    fun lex(text: CharSequence): List<RtToken> {
        val lexer = RattleLexer()
        lexer.start(text, 0, text.length, 0)
        val found = ArrayList<RtToken>()
        var gap = NO_GAP
        while (true) {
            val type = lexer.tokenType ?: break
            val spelling = text.subSequence(lexer.tokenStart, lexer.tokenEnd).toString()
            lexer.advance()
            if (type === RtTokens.WHITE_SPACE || RtTokens.COMMENTS.contains(type)) {
                gap = maxOf(gap, if (spelling.contains('\n')) LINE else SPACE)
                continue
            }
            found += RtToken(type, spelling, gap, -1)
            gap = NO_GAP
        }
        return found
    }

    fun flatten(trees: List<RtTokenTree>, into: MutableList<RtToken> = ArrayList()): MutableList<RtToken> {
        for (tree in trees) {
            when (tree) {
                is RtToken -> into += tree
                is RtTokenGroup -> {
                    into += tree.open
                    flatten(tree.children, into)
                    into += tree.close
                }
            }
        }
        return into
    }

    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

    /** The text of the tokens, spaced as they were written. [starts] gets where each token begins. */
    fun render(tokens: List<RtToken>, starts: IntArray? = null): String {
        val text = StringBuilder()
        for ((index, token) in tokens.withIndex()) {
            if (index > 0) {
                when {
                    token.gap == LINE -> text.append('\n')
                    token.gap == SPACE -> text.append(' ')
                    // Two tokens that would read as one are kept apart.
                    text.isNotEmpty() && token.text.isNotEmpty() && mayJoin(tokens[index - 1], token) -> text.append(' ')
                }
            }
            starts?.set(index, text.length)
            text.append(token.text)
        }
        return text.toString()
    }

    private fun mayJoin(first: RtToken, second: RtToken): Boolean {
        val before = first.text[first.text.length - 1]
        val after = second.text[0]
        if ((isWordChar(before) || before == '\'') && (isWordChar(after) || after == '"' || after == '\'' || after == '#')) return true
        if (isWordChar(before) || isWordChar(after) || before in "()[]{},;\"'" || after in "()[]{},;\"'") return false
        // Two signs that were written side by side stay so. Others might read as one sign.
        if (first.origin < 0 && second.origin < 0) return false
        return first.origin < 0 || first.origin + first.text.length != second.origin
    }
}

/** A part of what a rule asks of a call. */
private sealed class Pattern

private class PToken(val token: RtToken) : Pattern()

private class PGroup(val open: String, val children: List<Pattern>) : Pattern()

private class PVariable(val name: String, val fragment: String) : Pattern()

private class PRepeat(val children: List<Pattern>, val separator: RtToken?, val operator: Char) : Pattern() {
    val names: List<String> = namesOf(children)

    companion object {
        fun namesOf(patterns: List<Pattern>): List<String> = patterns.flatMap {
            when (it) {
                is PVariable -> listOf(it.name)
                is PRepeat -> it.names
                is PGroup -> namesOf(it.children)
                is PToken -> emptyList()
            }
        }
    }
}

/** A part of what a rule writes. */
private sealed class Output

private class OToken(val token: RtToken) : Output()

private class OGroup(val open: RtToken, val children: List<Output>, val close: RtToken) : Output()

private class OVariable(val name: String, val dollar: RtToken) : Output()

private class OCrate(val dollar: RtToken) : Output()

private class ORepeat(val children: List<Output>, val separator: RtToken?, val dollar: RtToken) : Output() {
    val names: Set<String> = namesOf(children)

    companion object {
        fun namesOf(outputs: List<Output>): Set<String> = outputs.flatMapTo(LinkedHashSet()) {
            when (it) {
                is OVariable -> listOf(it.name)
                is ORepeat -> it.names
                is OGroup -> namesOf(it.children)
                is OToken -> ANTT_VARIABLE.findAll(it.token.text).map { found -> found.groupValues[1] }.toList()
                    .takeIf { _ -> it.token.type === RtTokens.ANTT_CODE }.orEmpty()
                is OCrate -> emptyList()
            }
        }

        val ANTT_VARIABLE = Regex("""\$([\p{L}_][\p{L}\p{N}_]*)""")
    }
}

/** What a variable matched: some trees, or for one inside a `$( .. )*`, what it matched each time. */
private sealed class Binding

private class Bound(val fragment: String, val trees: List<RtTokenTree>) : Binding()

private class Repeated(val items: MutableList<Binding> = ArrayList()) : Binding()

class RtMacroFailure(message: String) : Exception(message)

/** The rules of a `macro_rules!`. */
class RtMacroDefinition private constructor(private val rules: List<Rule>, private val deriveRules: List<Rule>) {
    private class Rule(val matcher: List<Pattern>, val body: List<Output>) {
        val isBuiltIn: Boolean
            get() = ((body.getOrNull(0) as? OToken)?.token?.text == "builtin") && ((body.getOrNull(1) as? OToken)?.token?.text == "#")
    }

    val isEmpty: Boolean get() = rules.isEmpty()

    /** Whether it has a rule `derive() (..) => {..}`, which `#[derive(NAME)]` runs on an item. */
    val derives: Boolean get() = deriveRules.isNotEmpty()

    /** What `#[derive(NAME)]` adds to the item whose trees are [item], or null if no such rule fits. */
    fun derive(item: List<RtTokenTree>, crate: String = "crate"): List<RtToken>? = expand(deriveRules, item, crate)

    /**
     * What a call with these [arguments], which are the trees inside its brackets, turns into. `$crate` is
     * written as [crate]. It is null if no rule fits.
     */
    fun expand(arguments: List<RtTokenTree>, crate: String = "crate"): List<RtToken>? = expand(rules, arguments, crate)

    /** The first rule that takes the input, with what its variables took. */
    private fun fitting(rules: List<Rule>, arguments: List<RtTokenTree>): Pair<Rule, Map<String, Binding>>? {
        for (rule in rules) {
            val matcher = Matcher()
            val matched = try {
                matcher.sequence(rule.matcher, 0, arguments, 0) { it == arguments.size }
            } catch (e: RtMacroFailure) {
                false
            } catch (e: StackOverflowError) {
                // A rule that takes its input a token at a time goes as deep as the input is long.
                false
            }
            if (!matched) continue
            val bindings = HashMap<String, Binding>()
            matcher.build(bindings)
            return rule to bindings
        }
        return null
    }

    private fun expand(rules: List<Rule>, arguments: List<RtTokenTree>, crate: String): List<RtToken>? {
        val (rule, bindings) = fitting(rules, arguments) ?: return null
        val out = ArrayList<RtToken>()
        return try {
            if (rule.isBuiltIn) return BuiltIn(rule, bindings, crate).write()
            Transcriber(crate, out).write(rule.body, bindings)
            out
        } catch (e: RtMacroFailure) {
            null
        } catch (e: StackOverflowError) {
            null
        }
    }

    /**
     * What a call with these [arguments] asks the compiler to refuse it with, if the rule that takes them is
     * `builtin # compile_error`: the text of its message, or all that was given if that is no plain text.
     */
    fun requestedError(arguments: List<RtTokenTree>): String? {
        val (rule, _) = fitting(rules, arguments) ?: return null
        if (!rule.isBuiltIn || (rule.body.getOrNull(2) as? OToken)?.token?.text != "compile_error") return null
        val first = arguments.firstOrNull()
        val text = (first as? RtToken)?.takeIf { it.type === RtTokens.STRING_LITERAL }?.text
        if (text != null && text.length >= 2 && text.startsWith("\"") && text.endsWith("\"")) return text.substring(1, text.length - 1)
        return RtMacroTokens.render(RtMacroTokens.flatten(arguments))
    }

    companion object {
        /** Reads the rules from a macro's text, from `macro_rules!` to its last bracket. */
        fun parse(text: CharSequence): RtMacroDefinition? {
            val trees = RtMacroTokens.read(text) ?: return null
            // Attributes may come first, and they have brackets too.
            val word = trees.indexOfFirst { it is RtToken && it.text == "macro_rules" }
            val body = trees.drop(word + 1).firstOrNull { it is RtTokenGroup } as? RtTokenGroup ?: return null
            val rules = ArrayList<Rule>()
            val deriveRules = ArrayList<Rule>()
            var index = 0
            val parts = body.children
            while (index < parts.size) {
                var matcher = parts[index]
                // `derive() (..) => {..}` is a rule for a derive, which no call runs.
                val isDerive = matcher is RtToken && matcher.text == "derive" && index + 2 < parts.size
                if (isDerive) {
                    index += 2
                    matcher = parts[index]
                }
                val arrow = parts.getOrNull(index + 1)
                val written = parts.getOrNull(index + 2)
                if (matcher !is RtTokenGroup || arrow !is RtToken || arrow.text != "=>" || written !is RtTokenGroup) return null
                (if (isDerive) deriveRules else rules) += Rule(patterns(matcher.children), outputs(written.children))
                index += 3
                if ((parts.getOrNull(index) as? RtToken)?.text == ";") index++
            }
            return RtMacroDefinition(rules, deriveRules)
        }

        private fun isWord(tree: RtTokenTree?): Boolean =
            tree is RtToken && tree.text.isNotEmpty() && (tree.text[0].isLetter() || tree.text[0] == '_')

        private fun isDollar(tree: RtTokenTree?): Boolean = tree is RtToken && tree.type === RtTokens.DOLLAR

        /** The separator and the operator after a `$( .. )`, and how many tokens they take. */
        private fun repetitionEnd(trees: List<RtTokenTree>, index: Int): Triple<RtToken?, Char, Int>? {
            val first = trees.getOrNull(index) as? RtToken ?: return null
            if (first.text == "*" || first.text == "+" || first.text == "?") return Triple(null, first.text[0], 1)
            val second = trees.getOrNull(index + 1) as? RtToken ?: return null
            if (second.text == "*" || second.text == "+") return Triple(first, second.text[0], 2)
            return null
        }

        private fun patterns(trees: List<RtTokenTree>): List<Pattern> {
            val found = ArrayList<Pattern>()
            var index = 0
            while (index < trees.size) {
                val tree = trees[index]
                val next = trees.getOrNull(index + 1)
                if (isDollar(tree) && next is RtTokenGroup && next.open.text == "(") {
                    val end = repetitionEnd(trees, index + 2)
                    if (end != null) {
                        found += PRepeat(patterns(next.children), end.first, end.second)
                        index += 2 + end.third
                        continue
                    }
                }
                val colon = trees.getOrNull(index + 2)
                val fragment = trees.getOrNull(index + 3)
                if (isDollar(tree) && isWord(next) && colon is RtToken && colon.text == ":" && isWord(fragment)) {
                    found += PVariable((next as RtToken).text, (fragment as RtToken).text)
                    index += 4
                    continue
                }
                found += when (tree) {
                    is RtToken -> PToken(tree)
                    is RtTokenGroup -> PGroup(tree.open.text, patterns(tree.children))
                }
                index++
            }
            return found
        }

        private fun outputs(trees: List<RtTokenTree>): List<Output> {
            val found = ArrayList<Output>()
            var index = 0
            while (index < trees.size) {
                val tree = trees[index]
                val next = trees.getOrNull(index + 1)
                if (isDollar(tree) && next is RtTokenGroup && next.open.text == "(") {
                    val end = repetitionEnd(trees, index + 2)
                    if (end != null) {
                        found += ORepeat(outputs(next.children), end.first, tree as RtToken)
                        index += 2 + end.third
                        continue
                    }
                }
                if (isDollar(tree) && isWord(next) && (next as RtToken).gap == RtMacroTokens.NO_GAP) {
                    found += if (next.text == "crate") OCrate(tree as RtToken) else OVariable(next.text, tree as RtToken)
                    index += 2
                    continue
                }
                found += when (tree) {
                    is RtToken -> OToken(tree)
                    is RtTokenGroup -> OGroup(tree.open, outputs(tree.children), tree.close)
                }
                index++
            }
            return found
        }
    }

    /**
     * What the compiler writes for a rule whose body is `builtin # NAME MODULE`, as in its
     * `syntax/expand/src/built_in.rt`. The rule's matcher takes the input apart as usual. Where only a build
     * knows the value, as for `line!()` or `env!(..)`, a value of the same type stands for it.
     */
    private class BuiltIn(val rule: Rule, val bindings: Map<String, Binding>, val crate: String) {
        private val names = PRepeat.namesOf(rule.matcher)

        /** `MODULE`, with `$crate` written out. */
        private val module: List<RtToken> = ArrayList<RtToken>().also { Transcriber(crate, it).write(rule.body.drop(3), bindings) }

        private fun flat(binding: Binding?): List<Bound> = when (binding) {
            is Bound -> listOf(binding)
            is Repeated -> binding.items.flatMap(::flat)
            null -> emptyList()
        }

        /** What the rule's variable of this position took. */
        private fun values(index: Int): List<Bound> = names.getOrNull(index)?.let { flat(bindings[it]) }.orEmpty()

        /** The tokens of some fixed code, in which [M] stands for the module. */
        private fun quote(code: String, out: MutableList<RtToken>) {
            for ((index, part) in code.split(M).withIndex()) {
                if (index > 0) out += module
                out += RtMacroTokens.lex(part)
            }
        }

        private fun quoted(code: String): List<RtToken> = ArrayList<RtToken>().also { quote(code, it) }

        private fun text(content: String): RtToken = RtToken(RtTokens.STRING_LITERAL, "\"$content\"", RtMacroTokens.NO_GAP, -1)

        fun write(): List<RtToken>? {
            val first = values(0)
            return when ((rule.body.getOrNull(2) as? OToken)?.token?.text) {
                "stringify" -> listOf(text(RtMacroTokens.render(first.flatMap { RtMacroTokens.flatten(it.trees) }).replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")))
                "concat", "file", "module_path", "include_str", "env" -> listOf(text(""))
                "line", "column" -> quoted("0u32")
                "cfg" -> quoted("true")
                "if_debug_assertions" -> RtMacroTokens.flatten(first.singleOrNull()?.trees ?: return null)
                "pin" -> quoted("&pin mut (") + RtMacroTokens.flatten(first.singleOrNull()?.trees ?: return null) + quoted(")")
                "option_env" -> quoted("$M::<&'static str>::None")
                "format_args", "format_value", "format_args_nl", "print", "print_nl", "check_format" -> format(first.singleOrNull() ?: return null, values(1))
                // The tests are those of a build, which is not here: the list is empty.
                "with_tests", "with_io_tests" -> RtMacroTokens.flatten(first.singleOrNull()?.trees ?: return null) + quoted("! { }")
                "derive_debug" -> debug(first.singleOrNull()?.trees ?: return null)
                // `compile_error` writes nothing: see [RtMacroDefinition.requestedError].
                else -> null
            }
        }

        /** Splits at the commas that are in no `<..>`. */
        private fun parts(trees: List<RtTokenTree>): List<List<RtTokenTree>> {
            val found = ArrayList<List<RtTokenTree>>()
            var part = ArrayList<RtTokenTree>()
            var depth = 0
            for ((index, tree) in trees.withIndex()) {
                val text = (tree as? RtToken)?.text
                // The `>` of `->` and of `=>` closes nothing.
                val before = (trees.getOrNull(index - 1) as? RtToken)?.text
                when {
                    text == "<" || text == "<<" -> depth += text.length
                    (text == ">" || text == ">>") && before != "-" && before != "=" -> depth = maxOf(0, depth - text.length)
                }
                if (text == "," && depth == 0) {
                    found += part
                    part = ArrayList()
                } else {
                    part += tree
                }
            }
            if (part.isNotEmpty()) found += part
            return found
        }

        /** A field, a variant or a parameter without its attributes and its `pub`. */
        private fun bare(part: List<RtTokenTree>): List<RtTokenTree> {
            var index = 0
            while (index < part.size) {
                val text = (part[index] as? RtToken)?.text
                index += when {
                    text == "#" && part.getOrNull(index + 1) is RtTokenGroup -> 2
                    text == "pub" && (part.getOrNull(index + 1) as? RtTokenGroup)?.open?.text == "(" -> 2
                    text == "pub" -> 1
                    else -> break
                }
            }
            return part.drop(index)
        }

        /** The arm of the `match` for a struct or a variant with these fields, as `arm` of the compiler's `built_in/debug.rt`. */
        private fun arm(path: String, name: String, fields: RtTokenGroup?): String {
            val shown = name.removePrefix("r#")
            val alone = "return __formatter.write_str(\"$shown\")"
            if (fields == null) return "$path {} => $alone,"
            val isNamed = fields.open.text == "{"
            val (open, close) = if (isNamed) "{" to "}" else "(" to ")"
            val patterns = StringBuilder()
            val calls = StringBuilder()
            val rest = StringBuilder()
            for ((index, written) in parts(fields.children).withIndex()) {
                val field = bare(written)
                val label = if (isNamed) (field.firstOrNull() as? RtToken)?.text ?: continue else ""
                if (field.isEmpty()) continue
                if (rest.isEmpty()) {
                    rest.append("$M::derived::first(__formatter, \"$shown\"")
                } else {
                    calls.append("$M::derived::next(")
                    rest.append(", __formatter")
                }
                patterns.append(if (isNamed) "$label: " else "").append("__field_$index, ")
                rest.append(", \"${label.removePrefix("r#")}\", __field_$index)")
            }
            if (rest.isEmpty()) return "$path$open$close => $alone,"
            return "$path$open $patterns$close => return $M::derived::last($calls$rest, __formatter, $isNamed),"
        }

        /**
         * `#[derive(Debug)]`, as the compiler's `built_in/debug.rt` writes it: an impl whose `fmt` has an arm
         * for the struct or for each variant. Each type parameter is to be `Debug`, and so is each `T::Item`
         * that a field names.
         */
        private fun debug(item: List<RtTokenTree>): List<RtToken>? {
            val word = item.indexOfFirst { it is RtToken && (it.text == "struct" || it.text == "enum") }
            val name = (item.getOrNull(word + 1) as? RtToken)?.takeIf { word >= 0 && it.type === RtTokens.IDENTIFIER } ?: return null
            val isEnum = (item[word] as RtToken).text == "enum"
            var index = word + 2

            // The type's parameters, which the impl has without their defaults.
            val generics = ArrayList<RtTokenTree>()
            if ((item.getOrNull(index) as? RtToken)?.text == "<") {
                var depth = 0
                while (index < item.size) {
                    val tree = item[index]
                    val text = (tree as? RtToken)?.text
                    val before = (item.getOrNull(index - 1) as? RtToken)?.text
                    val opens = text == "<" || text == "<<"
                    val closes = (text == ">" || text == ">>") && before != "-" && before != "="
                    if (opens) depth += text!!.length
                    if (closes) depth -= text!!.length
                    index++
                    if (depth <= 0) {
                        // `>>` ends a parameter's own list too.
                        if (text == ">>") generics += RtMacroTokens.lex(">")
                        break
                    }
                    if (!(opens && depth == text!!.length)) generics += tree
                }
            }
            val parameters = StringBuilder()
            val arguments = StringBuilder()
            val bounds = StringBuilder()
            val typeParameters = ArrayList<String>()
            for (written in parts(generics)) {
                val parameter = bare(written)
                val first = (parameter.firstOrNull() as? RtToken) ?: continue
                val isConst = first.text == "const"
                val named = (if (isConst) parameter.getOrNull(1) as? RtToken else first)?.text ?: continue
                val default = parameter.indexOfFirst { it is RtToken && it.text == "=" }
                parameters.append(RtMacroTokens.render(RtMacroTokens.flatten(if (default < 0) parameter else parameter.take(default)))).append(", ")
                arguments.append(named).append(", ")
                if (!isConst && first.type === RtTokens.IDENTIFIER) {
                    typeParameters += named
                    bounds.append("$named: $M::Debug, ")
                }
            }

            // The last tree is the fields, the variants or a semicolon; a `where` before it is the type's.
            val last = item.lastOrNull()
            val body = last as? RtTokenGroup ?: item.subList(minOf(index, item.size), item.size)
                .takeWhile { (it as? RtToken)?.text != "where" }.firstOrNull { it is RtTokenGroup && it.open.text == "(" } as? RtTokenGroup
            val predicates = ArrayList<RtTokenTree>()
            var isInside = false
            for (position in index until item.size - 1) {
                val tree = item[position]
                val text = (tree as? RtToken)?.text
                isInside = isInside || (text == "logic" && (item.getOrNull(position + 1) as? RtToken)?.type === RtTokens.IDENTIFIER)
                if (isInside && tree !== body) predicates += tree
                isInside = isInside || text == "where"
            }

            val arms = StringBuilder()
            val fields = ArrayList<RtTokenTree>()
            if (isEnum) {
                for (written in parts((last as? RtTokenGroup)?.children ?: return null)) {
                    val variant = bare(written)
                    val called = (variant.firstOrNull() as? RtToken)?.text ?: continue
                    val group = variant.getOrNull(1) as? RtTokenGroup
                    arms.append(arm("Self::$called", called, group)).append(" ")
                    group?.let { fields += it.children }
                }
            } else {
                arms.append(arm("Self", name.text, body))
                body?.let { fields += it.children }
            }

            // `T::Item: Debug` for each `T::Item` in a field.
            val projections = LinkedHashSet<String>()
            val flat = RtMacroTokens.flatten(fields)
            for ((position, token) in flat.withIndex()) {
                if (token.text !in typeParameters || flat.getOrNull(position - 1)?.text == "::") continue
                if (flat.getOrNull(position + 1)?.text != "::") continue
                val member = flat.getOrNull(position + 2)?.takeIf { it.type === RtTokens.IDENTIFIER } ?: continue
                projections += "${token.text}::${member.text}"
            }
            for (projection in projections) bounds.append("for<> $projection: $M::Debug, ")

            val out = ArrayList<RtToken>()
            quote("impl" + (if (parameters.isEmpty()) "" else "<$parameters>") + " $M::Debug for ${name.text}<$arguments> where $bounds", out)
            out += RtMacroTokens.flatten(predicates)
            val subject = if (arms.isEmpty()) "*self" else "self"
            quote(" { fn fmt(&self, __formatter: &mut $M::Formatter<'_>) -> $M::Result { match $subject { $arms } } }", out)
            return out
        }

        /** An argument after the format string. Its name is empty if it has only a position. */
        private class Given(val name: String, val expression: List<RtToken>)

        /**
         * `format_args!`. For `"a{}b{y:>4?}", x` it writes
         * `(match (&(x), &y,) { (__argument_0, __argument_1,) => fmt::Arguments::new("a").display(__argument_0, "b").debug(__argument_1, "") })`,
         * as the compiler's `built_in/format.rt` does, without the hole's options that take no argument.
         */
        private fun format(literal: Bound, written: List<Bound>): List<RtToken>? {
            val name = (rule.body[2] as OToken).token.text
            val token = literal.trees.singleOrNull() as? RtToken ?: return null
            if (token.type !== RtTokens.STRING_LITERAL || token.text.length < 2 || !token.text.startsWith("\"") || !token.text.endsWith("\"")) return null
            val content = token.text.substring(1, token.text.length - 1)
            val given = ArrayList<Given>()
            for (value in written) {
                val trees = value.trees
                val isNamed = trees.size >= 3 && (trees[0] as? RtToken)?.type === RtTokens.IDENTIFIER && (trees[1] as? RtToken)?.text == "="
                given += if (isNamed) Given((trees[0] as RtToken).text, RtMacroTokens.flatten(trees.drop(2))) else Given("", RtMacroTokens.flatten(trees))
            }
            val positional = given.size

            /** The variable for an argument that the format string names by a position, a name, or nothing. */
            var next = 0
            fun reference(argument: String, at: Int): String {
                val position = when {
                    argument.isEmpty() -> next++
                    argument.all(Char::isDigit) -> argument.toIntOrNull() ?: throw RtMacroFailure(RattleSharedBundle.message("macro.engine.the.format.string.is.malformed"))
                    else -> given.indexOfFirst { it.name == argument }.takeIf { it >= 0 } ?: run {
                        // A name in the format string means what it would where that string was written. The compiler
                        // borrows it once however often it is named; here each place has a token that comes from it.
                        val origin = if (token.origin < 0) -1 else token.origin + 1 + at
                        given += Given("", listOf(RtToken(RtTokens.IDENTIFIER, argument, RtMacroTokens.NO_GAP, origin)))
                        given.size - 1
                    }
                }
                if (position >= given.size || ((argument.isEmpty() || argument.all(Char::isDigit)) && position >= positional)) throw RtMacroFailure(RattleSharedBundle.message("macro.engine.the.format.string.has.a.hole.with"))
                return "__argument_$position"
            }

            val isLine = name == "format_args_nl" || name == "print_nl"
            val calls = StringBuilder()
            val piece = StringBuilder()
            var start: String? = null
            fun close(): String = piece.toString().also { piece.setLength(0) }
            var pending: String? = null
            var index = 0
            while (index < content.length) {
                val c = content[index]
                if ((c == '{' || c == '}') && content.getOrNull(index + 1) == c) {
                    piece.append(c)
                    index += 2
                } else if (c == '{') {
                    val end = content.indexOf('}', index)
                    if (end < 0) throw RtMacroFailure(RattleSharedBundle.message("macro.engine.the.format.string.is.malformed"))
                    val before = close()
                    if (start == null) start = before else calls.append(pending).append("\"").append(before).append("\")")
                    val hole = content.substring(index + 1, end)
                    val colon = hole.indexOf(':')
                    val argument = (if (colon < 0) hole else hole.substring(0, colon)).trim()
                    val options = if (colon < 0) "" else hole.substring(colon + 1)
                    val shown = reference(argument, index + 1)
                    // `{:width$}` and `{:.precision$}` read a count from an argument, and `{:.*}` from the next one.
                    for (count in COUNT.findAll(options)) {
                        val method = if (options.getOrNull(count.range.first - 1) == '.') "precision_from" else "width_from"
                        calls.append(".").append(method).append("(").append(reference(count.groupValues[1], index + 2 + colon + count.range.first)).append(")")
                    }
                    if (options.contains(".*")) calls.append(".precision_from(").append(reference("", index)).append(")")
                    val kind = options.takeLastWhile { it.isLetterOrDigit() || it == '?' }.let { if (it.endsWith("$")) "" else it }
                    val method = METHODS[kind.dropWhile(Char::isDigit)] ?: "display"
                    pending = ".$method($shown, "
                    index = end + 1
                } else if (c == '\\' && index + 1 < content.length) {
                    piece.append(c).append(content[index + 1])
                    index += 2
                } else {
                    piece.append(c)
                    index++
                }
            }
            if (isLine) piece.append("\\n")
            val last = close()
            if (start == null) start = last else calls.append(pending).append("\"").append(last).append("\")")
            val hasHoles = pending != null

            val arguments = ArrayList<RtToken>()
            when {
                name == "check_format" -> quote("()", arguments)
                name == "print" || name == "print_nl" -> quote("$M::Arguments::begin(&mut $M::Option::None, \"$start\")$calls.print()", arguments)
                name == "format_value" && !hasHoles -> quote("$M::Arguments { pieces: $M::Start { text: \"$start\" }, options: () }", arguments)
                else -> quote("$M::Arguments::new(\"$start\")$calls", arguments)
            }
            if (given.isEmpty()) return arguments

            // Every argument is evaluated before any is shown.
            val out = ArrayList<RtToken>()
            quote("(match (", out)
            for ((position, argument) in given.withIndex()) {
                out += gapped(quoted("&("), if (position == 0) RtMacroTokens.NO_GAP else RtMacroTokens.SPACE)
                out += gapped(argument.expression, RtMacroTokens.NO_GAP)
                quote("),", out)
            }
            quote(") { (" + given.indices.joinToString(", ") { "__argument_$it" } + ",) =>", out)
            out += gapped(arguments, RtMacroTokens.SPACE)
            quote(" })", out)
            return out
        }

        private fun gapped(tokens: List<RtToken>, gap: Int): List<RtToken> {
            val first = tokens.firstOrNull() ?: return tokens
            return listOf(RtToken(first.type, first.text, gap, first.origin)) + tokens.drop(1)
        }

        companion object {
            /** Where the module goes in fixed code. No text of a program has it. */
            private const val M = "\u0000"

            private val COUNT = Regex("([A-Za-z_][A-Za-z0-9_]*|[0-9]+)\\$")

            /** The methods of `fmt::Arguments` that show an argument, by the end of the hole's options. */
            private val METHODS = mapOf(
                "" to "display", "?" to "debug", "b" to "binary", "o" to "octal", "x" to "lower_hex", "X" to "upper_hex",
                "x?" to "in_lower_hex().debug", "X?" to "in_upper_hex().debug", "e" to "lower_exp", "E" to "upper_exp", "p" to "pointer",
            )
        }
    }

    // Matching

    private class Bind(val name: String, val fragment: String, val trees: List<RtTokenTree>)

    private class Enter(val repeat: PRepeat)

    private object Iterate

    private object Leave

    /**
     * Tries a rule against a call. It takes each `$( .. )*` as often as it can, and comes back to take it
     * less often when the rest then doesn't fit.
     */
    private class Matcher {
        private val events = ArrayList<Any>()
        private var fuel = 200_000
        private val ends = IdentityHashMap<List<RtTokenTree>, HashMap<Pair<Int, String>, Int>>()

        private fun spend() {
            if (--fuel < 0) throw RtMacroFailure(RattleSharedBundle.message("macro.engine.the.macro.takes.too.long.to.match"))
        }

        private fun cut(size: Int) {
            while (events.size > size) events.removeAt(events.size - 1)
        }

        fun sequence(patterns: List<Pattern>, at: Int, input: List<RtTokenTree>, position: Int, then: (Int) -> Boolean): Boolean {
            spend()
            if (at == patterns.size) return then(position)
            val tree = input.getOrNull(position)
            when (val pattern = patterns[at]) {
                is PToken -> {
                    if (tree !is RtToken || tree.text != pattern.token.text) return false
                    return sequence(patterns, at + 1, input, position + 1, then)
                }
                is PGroup -> {
                    if (tree !is RtTokenGroup || tree.open.text != pattern.open) return false
                    val inside = tree.children
                    return sequence(pattern.children, 0, inside, 0) { end ->
                        end == inside.size && sequence(patterns, at + 1, input, position + 1, then)
                    }
                }
                is PVariable -> {
                    val length = length(pattern.fragment, input, position) ?: return false
                    val before = events.size
                    events += Bind(pattern.name, pattern.fragment, input.subList(position, position + length))
                    if (sequence(patterns, at + 1, input, position + length, then)) return true
                    cut(before)
                    return false
                }
                is PRepeat -> {
                    val before = events.size
                    events += Enter(pattern)
                    if (repeat(pattern, input, position, 0) { end -> sequence(patterns, at + 1, input, end, then) }) return true
                    cut(before)
                    return false
                }
            }
        }

        private fun repeat(pattern: PRepeat, input: List<RtTokenTree>, position: Int, count: Int, then: (Int) -> Boolean): Boolean {
            spend()
            val before = events.size
            if (pattern.operator != '?' || count == 0) {
                var start = position
                var mayGoOn = true
                if (count > 0 && pattern.separator != null) {
                    val separator = input.getOrNull(position)
                    if (separator is RtToken && separator.text == pattern.separator.text) start++ else mayGoOn = false
                }
                if (mayGoOn) {
                    events += Iterate
                    val matched = sequence(pattern.children, 0, input, start) { end ->
                        // A turn that takes nothing would never end.
                        end > position && repeat(pattern, input, end, count + 1, then)
                    }
                    if (matched) return true
                    cut(before)
                }
            }
            if (pattern.operator == '+' && count == 0) return false
            events += Leave
            if (then(position)) return true
            cut(before)
            return false
        }

        private var read = 0

        fun build(frame: MutableMap<String, Binding>) {
            while (read < events.size) {
                when (val event = events[read]) {
                    is Bind -> {
                        frame[event.name] = Bound(event.fragment, event.trees)
                        read++
                    }
                    is Enter -> {
                        read++
                        val lists = event.repeat.names.associateWith { Repeated() }
                        frame.putAll(lists)
                        while (events.getOrNull(read) === Iterate) {
                            read++
                            val turn = HashMap<String, Binding>()
                            build(turn)
                            for ((name, list) in lists) turn[name]?.let { list.items += it }
                        }
                        if (events.getOrNull(read) === Leave) read++
                    }
                    else -> return
                }
            }
        }

        /** How many trees from [position] on the fragment takes, or null if none starts there. */
        private fun length(fragment: String, input: List<RtTokenTree>, position: Int): Int? {
            val known = ends.getOrPut(input) { HashMap() }
            val key = position to fragment
            known[key]?.let { return if (it < 0) null else it }
            val found = measure(fragment, input, position)
            known[key] = found ?: -1
            return found
        }

        private fun measure(fragment: String, input: List<RtTokenTree>, position: Int): Int? {
            val first = input.getOrNull(position)
            val token = first as? RtToken
            when (fragment) {
                "vis" -> {
                    if (token?.text != "pub") return 0
                    val scope = input.getOrNull(position + 1)
                    return if (scope is RtTokenGroup && scope.open.text == "(") 2 else 1
                }
            }
            if (first == null) return null
            return when (fragment) {
                "tt" -> 1
                "ident" -> if (isWord(first) && token!!.text != "_" && !RtTokens.LITERALS.contains(token.type) || token?.type === RtTokens.TRUE || token?.type === RtTokens.FALSE) 1 else null
                "lifetime" -> if (token?.type === RtTokens.LIFETIME) 1 else null
                "literal" -> {
                    val signed = token?.text == "-"
                    val value = (if (signed) input.getOrNull(position + 1) else first) as? RtToken
                    if (value != null && RtTokens.LITERALS.contains(value.type)) (if (signed) 2 else 1) else null
                }
                "block" -> if (first is RtTokenGroup && first.open.text == "{") 1 else null
                "meta" -> meta(input, position)
                "expr" -> if (token?.type === RtTokens.LET) null else parsed(input, position) { expression() }
                "ty" -> parsed(input, position) { type(report = false) }
                "pat" -> parsed(input, position) { pattern(report = false) }
                "pat_param" -> parsed(input, position) { alternative() }
                "path" -> if (token != null && (isWord(token) || token.text == "::")) parsed(input, position) { path(inType = true); true } else null
                "item" -> parsed(input, position, whole = true) { item() }
                "stmt" -> statement(input, position)
                else -> null
            }
        }

        private fun meta(input: List<RtTokenTree>, position: Int): Int? {
            var end = position
            while (true) {
                val token = input.getOrNull(end) as? RtToken ?: break
                if (!isWord(token) && token.text != "::") break
                end++
            }
            if (end == position) return null
            val next = input.getOrNull(end)
            if (next is RtTokenGroup) return end + 1 - position
            if (next is RtToken && next.text == "=") {
                val value = parsed(input, end + 1) { expression() } ?: return null
                return end + 1 + value - position
            }
            return end - position
        }

        /** A statement is without its `;`. */
        private fun statement(input: List<RtTokenTree>, position: Int): Int? {
            val first = input[position] as? RtToken
            if (first?.text == ";") return null
            if (first?.type === RtTokens.LET) {
                var end = position
                while (end < input.size && (input[end] as? RtToken)?.text != ";") end++
                return end - position
            }
            val asItem = if (first != null && RtTokens.KEYWORDS.containsValue(first.type)) parsed(input, position, whole = true) { if (atItem()) item() else false } else null
            return asItem ?: parsed(input, position) { expression() }
        }

        private fun isSimple(tree: RtTokenTree): Boolean =
            tree is RtToken && (tree.type === RtTokens.IDENTIFIER || RtTokens.LITERALS.contains(tree.type))

        private fun endsFragment(tree: RtTokenTree?): Boolean =
            tree == null || tree is RtToken && (tree.text == "," || tree.text == ";" || tree.text == "=>")

        /** Asks the parser how far a piece of the grammar goes. */
        private fun parsed(input: List<RtTokenTree>, position: Int, whole: Boolean = false, parse: RtParsing.() -> Boolean): Int? {
            if (position >= input.size) return null
            // Most arguments are a name or a number.
            if (isSimple(input[position]) && endsFragment(input.getOrNull(position + 1))) return 1
            // Only an item goes past a `;`.
            var limit = if (whole) input.size else position
            while (limit < input.size && (input[limit] as? RtToken)?.text != ";") limit++
            if (limit < input.size && limit == position) return null
            val tokens = ArrayList<RtToken>()
            val firsts = IntArray(limit - position + 1)
            for (index in position until limit) {
                firsts[index - position] = tokens.size
                RtMacroTokens.flatten(listOf(input[index]), tokens)
            }
            firsts[limit - position] = tokens.size
            fuel -= tokens.size
            spend()
            val starts = IntArray(tokens.size)
            val text = RtMacroTokens.render(tokens, starts)
            val builder = PsiBuilderFactory.getInstance().createBuilder(DEFINITION, RattleLexer(), text)
            val parsing = RtParsing(builder)
            if (!parsing.parse() || parsing.errors > 0) return null
            val reached = if (builder.eof()) text.length else builder.currentOffset
            for (count in 1..limit - position) {
                val next = firsts[count]
                val start = if (next < tokens.size) starts[next] else text.length
                if (start == reached) return count
                if (start > reached) return null
            }
            return null
        }

        companion object {
            private val DEFINITION = RattleParserDefinition()
        }
    }

    // Writing

    private class Transcriber(val crate: String, val out: MutableList<RtToken>) {
        private fun emit(token: RtToken) {
            if (out.size > 400_000) throw RtMacroFailure(RattleSharedBundle.message("macro.engine.the.macro.writes.too.much"))
            out += token
        }

        private fun spaced(token: RtToken, gap: Int): RtToken =
            if (token.gap == gap) token else RtToken(token.type, token.text, gap, token.origin)

        fun write(outputs: List<Output>, bindings: Map<String, Binding>) {
            for (output in outputs) {
                when (output) {
                    is OToken -> emit(if (output.token.type === RtTokens.ANTT_CODE) inAntt(output.token, bindings) else output.token)
                    is OGroup -> {
                        emit(output.open)
                        write(output.children, bindings)
                        emit(output.close)
                    }
                    is OCrate -> for ((index, token) in (RtMacroTokens.read(crate) ?: emptyList()).let { RtMacroTokens.flatten(it) }.withIndex()) {
                        emit(spaced(token, if (index == 0) output.dollar.gap else RtMacroTokens.NO_GAP))
                    }
                    is OVariable -> {
                        val bound = bindings[output.name] as? Bound
                        if (bound == null) {
                            if (bindings[output.name] != null) throw RtMacroFailure(RattleSharedBundle.message("macro.engine.repeats.and.is.written.outside.a.repetition", output.name))
                            // A `$name` that is no variable is written as it is.
                            emit(output.dollar)
                            emit(RtToken(RtTokens.IDENTIFIER, output.name, RtMacroTokens.NO_GAP, -1))
                        } else {
                            variable(bound, output.dollar.gap)
                        }
                    }
                    is ORepeat -> {
                        val lists = output.names.mapNotNull { name -> (bindings[name] as? Repeated)?.let { name to it } }
                        if (lists.isEmpty()) throw RtMacroFailure(RattleSharedBundle.message("macro.engine.a.repetition.names.no.variable.that.repeats"))
                        val count = lists.minOf { it.second.items.size }
                        for (turn in 0 until count) {
                            if (turn > 0 && output.separator != null) emit(output.separator)
                            val inner = HashMap(bindings)
                            for ((name, list) in lists) inner[name] = list.items[turn]
                            val first = out.size
                            write(output.children, inner)
                            // A turn starts as far from what is before it as the `$(` was, and apart from the turn before.
                            if (first < out.size) {
                                val leading = output.children.firstOrNull()
                                val gap = when {
                                    turn == 0 -> output.dollar.gap
                                    output.separator != null -> maxOf(output.dollar.gap, RtMacroTokens.SPACE)
                                    // Trees that are written one after another are spaced as the call spaced them.
                                    leading is OVariable && out[first].origin >= 0 ->
                                        ((inner[leading.name] as? Bound)?.trees?.firstOrNull()?.let { RtMacroTokens.flatten(listOf(it)).first().gap }) ?: RtMacroTokens.NO_GAP
                                    else -> maxOf(output.dollar.gap, RtMacroTokens.SPACE)
                                }
                                if (out[first].gap < gap) out[first] = spaced(out[first], gap)
                            }
                        }
                    }
                }
            }
        }

        /** An expression of more than one tree is kept whole by parentheses, as the compiler's unseen brackets do. */
        private fun variable(bound: Bound, gap: Int) {
            val tokens = RtMacroTokens.flatten(bound.trees)
            if (tokens.isEmpty()) return
            val wrap = bound.fragment == "expr" && bound.trees.size > 1
            if (wrap) emit(RtToken(RtTokens.LPAREN, "(", gap, -1))
            for ((index, token) in tokens.withIndex()) {
                emit(if (index == 0) spaced(token, if (wrap) RtMacroTokens.NO_GAP else gap) else token)
            }
            if (wrap) emit(RtToken(RtTokens.RPAREN, ")", RtMacroTokens.NO_GAP, -1))
        }

        /** AnTT text is one token, so the variables in it are replaced as text. */
        private fun inAntt(token: RtToken, bindings: Map<String, Binding>): RtToken {
            if (!token.text.contains('$')) return token
            val text = ORepeat.ANTT_VARIABLE.replace(token.text) { found ->
                val bound = bindings[found.groupValues[1]] as? Bound
                if (bound == null) found.value else RtMacroTokens.render(RtMacroTokens.flatten(bound.trees))
            }
            return RtToken(token.type, text, token.gap, token.origin)
        }
    }
}
