package ai.dev.tools.rattle.project

/**
 * What a `BUILD.bazel` file says of the crates of its folder. It is read as text: each call with a `name`
 * is a rule, and the strings of its `deps` and `test_deps` are labels.
 */
object RtBuildFile {
    val FILE_NAMES: Set<String> = setOf("BUILD.bazel", "BUILD")

    data class Rule(
        val kind: String,
        val name: String,
        val deps: List<String>,
        val testDeps: List<String>,
        /** For a `rattle_test`: the crate whose tests it runs, as `:stack`. */
        val crate: String? = null,
        /** Whether its proofs are checked: `proved = False` says that they are not. */
        val proved: Boolean = true,
    ) {
        /**
         * Whether Bazel has `NAME.dev`, the target that rechecks the crate as it is edited: the rules'
         * `_add_dev` (`bazel/rules.bzl`) makes one for a proved crate whose name has no dot, and for its
         * `NAME.tests`.
         */
        val hasDev: Boolean get() = proved && '.' !in name.removeSuffix(".tests")

        /** A crate's name is its target's, up to the first dot. */
        val crateName: String get() = name.substringBefore('.')
    }

    /** A label, such as `@rattle//library/std` or `//tests/a:b` or `:b`. */
    data class Label(val packagePath: String?, val target: String) {
        val crateName: String get() = target.substringBefore('.')
    }

    fun label(text: String): Label? {
        val withoutRepository = if (text.startsWith("@")) text.substringAfter("//", "").let { "//$it" } else text
        return when {
            withoutRepository.startsWith("//") -> {
                val path = withoutRepository.removePrefix("//")
                val packagePath = path.substringBefore(':')
                val target = if (':' in path) path.substringAfter(':') else packagePath.substringAfterLast('/')
                if (target.isEmpty()) null else Label(packagePath, target)
            }
            withoutRepository.startsWith(":") -> Label(null, withoutRepository.removePrefix(":")).takeIf { it.target.isNotEmpty() }
            else -> null
        }
    }

    fun parse(text: CharSequence): List<Rule> {
        val rules = ArrayList<Rule>()
        var i = 0
        val length = text.length
        while (i < length) {
            val c = text[i]
            when {
                c == '#' -> i = lineEnd(text, i)
                c == '"' || c == '\'' -> i = stringEnd(text, i)
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < length && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '.')) i++
                    val kind = text.subSequence(start, i).toString()
                    var open = i
                    while (open < length && (text[open] == ' ' || text[open] == '\t')) open++
                    if (open < length && text[open] == '(') {
                        val arguments = HashMap<String, List<String>>()
                        val denied = HashSet<String>()
                        val computed = HashSet<String>()
                        i = arguments(text, open + 1, arguments, denied, computed)
                        // A name that is put together, as `mode + "_library"`, is known only to Bazel.
                        val name = arguments["name"]?.singleOrNull()?.takeIf { "name" !in computed }
                        if (name != null) {
                            rules += Rule(kind, name, arguments["deps"].orEmpty(), arguments["test_deps"].orEmpty(), arguments["crate"]?.singleOrNull(), "proved" !in denied)
                        }
                    }
                }
                else -> i++
            }
        }
        return rules
    }

    private val CRATE_RULE = Regex("\\b(rattle_library|rattle_binary)\\s*\\(")

    /**
     * What to write where, so that the rule called [rule] has [label] among its `deps`: a place in the
     * text and what goes there. It is null if the rule or its list can't be read.
     */
    fun withDep(text: CharSequence, rule: String, label: String): Pair<Int, String>? {
        for (call in CRATE_RULE.findAll(text)) {
            val open = call.range.last
            val found = HashMap<String, List<String>>()
            val computed = HashSet<String>()
            val end = arguments(text, open + 1, found, HashSet(), computed)
            if (found["name"]?.singleOrNull() != rule || "name" in computed) continue
            val body = text.subSequence(open + 1, end - 1)
            val deps = Regex("(?m)^([ \\t]*)deps\\s*=\\s*\\[").find(body)
            if ("deps" in computed || (deps == null && "deps" in found)) return null
            if (deps == null) {
                // After the name's line, as the first of the lists.
                val name = Regex("(?m)^([ \\t]*)name\\s*=\\s*\"[^\"\\n]*\",[ \\t]*\\n").find(body) ?: return null
                return open + 1 + name.range.last + 1 to "${name.groupValues[1]}deps = [\"$label\"],\n"
            }
            val listStart = open + 1 + deps.range.last + 1
            val close = text.indexOf(']', listStart).takeIf { it >= 0 } ?: return null
            val inside = text.subSequence(listStart, close)
            if (inside.isBlank()) return listStart to "\"$label\""
            if ('\n' !in inside) {
                val isFirst = found["deps"].orEmpty().none { order(it) < order(label) }
                return if (isFirst) listStart to "\"$label\", " else close to ", \"$label\""
            }
            // One to a line: before the first line whose label comes after this one.
            val indent = deps.groupValues[1] + "    "
            var at = listStart + inside.indexOf('\n') + 1
            while (at < close) {
                val lineEnd = text.indexOf('\n', at).takeIf { it in 0 until close } ?: break
                val line = text.subSequence(at, lineEnd).trim()
                val written = Regex("^\"([^\"]*)\"").find(line)?.groupValues?.get(1)
                if (written != null && order(written) > order(label)) break
                at = lineEnd + 1
            }
            return at to "$indent\"$label\",\n"
        }
        return null
    }

    /** The order of a build file's labels: those of the package, those of the module, those of other modules. */
    private fun order(label: String): String = when {
        label.startsWith(":") -> "0$label"
        label.startsWith("//") -> "1$label"
        else -> "2$label"
    }

    private fun lineEnd(text: CharSequence, from: Int): Int {
        var i = from
        while (i < text.length && text[i] != '\n') i++
        return i
    }

    /** The place after the string that starts at [from]. */
    private fun stringEnd(text: CharSequence, from: Int): Int {
        val quote = text[from]
        val isTriple = from + 2 < text.length && text[from + 1] == quote && text[from + 2] == quote
        var i = from + if (isTriple) 3 else 1
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\\' -> i += 2
                c == quote -> {
                    if (!isTriple) return i + 1
                    if (i + 2 < text.length && text[i + 1] == quote && text[i + 2] == quote) return i + 3
                    i++
                }
                c == '\n' && !isTriple -> return i
                else -> i++
            }
        }
        return text.length
    }

    /**
     * Reads a call's arguments from after its `(`, and gives the place after its `)`. The arguments whose
     * value is `False` go to [denied], and those whose value has a name or a `+` or `%` to [computed].
     */
    private fun arguments(
        text: CharSequence,
        from: Int,
        found: MutableMap<String, List<String>>,
        denied: MutableSet<String>,
        computed: MutableSet<String>,
    ): Int {
        var i = from
        var depth = 1
        var key: String? = null
        var strings = ArrayList<String>()
        fun close() {
            key?.let { found[it] = strings }
            key = null
            strings = ArrayList()
        }
        while (i < text.length) {
            val c = text[i]
            when {
                c == '#' -> i = lineEnd(text, i)
                c == '"' || c == '\'' -> {
                    val end = stringEnd(text, i)
                    val isTriple = end - i >= 6 && text[i + 1] == c && text[i + 2] == c
                    val margin = if (isTriple) 3 else 1
                    if (key != null && end - margin >= i + margin) strings += text.subSequence(i + margin, end - margin).toString()
                    i = end
                }
                c == '(' || c == '[' || c == '{' -> {
                    depth++
                    i++
                }
                c == ')' || c == ']' || c == '}' -> {
                    depth--
                    i++
                    if (depth == 0) {
                        close()
                        return i
                    }
                }
                c == ',' && depth == 1 -> {
                    close()
                    i++
                }
                depth == 1 && key == null && (c.isLetter() || c == '_') -> {
                    val start = i
                    while (i < text.length && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                    var after = i
                    while (after < text.length && text[after].isWhitespace()) after++
                    if (after < text.length && text[after] == '=' && (after + 1 >= text.length || text[after + 1] != '=')) {
                        key = text.subSequence(start, i).toString()
                        i = after + 1
                    }
                }
                depth == 1 && key != null && (c.isLetter() || c == '_') -> {
                    val start = i
                    while (i < text.length && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                    val word = text.subSequence(start, i).toString()
                    if (word == "False") key?.let { denied += it }
                    if (word != "False" && word != "True" && word != "None") key?.let { computed += it }
                }
                depth == 1 && key != null && (c == '+' || c == '%') -> {
                    key?.let { computed += it }
                    i++
                }
                else -> i++
            }
        }
        close()
        return i
    }
}
