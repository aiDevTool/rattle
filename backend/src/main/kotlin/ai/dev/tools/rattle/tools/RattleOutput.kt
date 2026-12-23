package ai.dev.tools.rattle.tools

import ai.dev.tools.rattle.ide.RattleBundle

/**
 * What `rattle` prints for a crate that it refuses, read back into data.
 *
 * The form is the compiler's own (`compiler/cli/src/render.rt` and `compiler/cli/rattle/src/sources.rt`):
 * `error: MESSAGE`, then the place as ` --> PATH:LINE:COLUMN` with the line of source and its underline,
 * then any `note: WORDS at PATH:LINE:COLUMN` with its own excerpt, then the message's other lines, each
 * behind four spaces. An empty line ends an error, and `found N errors` ends the report. Lines and columns
 * count from 1, and a column counts characters.
 */
object RattleOutput {
    data class Place(val path: String, val line: Int, val column: Int)

    data class Note(val words: String, val place: Place)

    class Diagnostic(
        val message: String,
        val place: Place?,
        /** How many characters of the line the error underlines. */
        val width: Int,
        val notes: List<Note>,
        /** The message's lines after the first, as the compiler wrote them. */
        val details: List<String>,
    ) {
        /** The goals that the message lists, if it is about a function's open goals. */
        val goals: GoalReport? by lazy { GoalReport.read(this) }

        /**
         * What the message offers to paste. An error that lists no goals may offer some too, as the one
         * that asks for a recursion's size does ("define it in proofs/Invariants.antt, like this:").
         */
        val pastes: List<Paste> by lazy { goals?.pastes ?: Paste.read(details) }

        val text: String get() = (listOf(message) + details).joinToString("\n")
    }

    private val ESCAPE = Regex("\u001B\\[[0-9;]*[A-Za-z]")
    private val ARROW = Regex("^ *--> (.+):(\\d+):(\\d+)$")
    private val NOTE_AT = Regex("^note: (.*) at (.+):(\\d+):(\\d+)$")
    private val GUTTER = Regex("^ *\\d* \\|( .*)?$")
    private val UNDERLINE = Regex("^ *\\| *(\\^+)$")
    private val COUNT = Regex("^found \\d+ errors?$")
    private const val ERROR = "error: "
    private const val DETAIL = "    "

    /** A place that a line of the report names, with where its path stands in the line. */
    fun placeIn(line: String): Pair<Place, IntRange>? {
        val match = ARROW.find(line) ?: NOTE_AT.find(line) ?: return null
        val path = match.groups[match.groupValues.size - 3]!!
        val column = match.groups[match.groupValues.size - 1]!!
        val place = Place(path.value, match.groupValues[match.groupValues.size - 2].toInt(), column.value.toInt())
        return place to IntRange(path.range.first, column.range.last)
    }

    fun parse(output: String): List<Diagnostic> {
        val lines = ESCAPE.replace(output, "").replace("\r\n", "\n").split('\n')
        val found = ArrayList<Diagnostic>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (!line.startsWith(ERROR)) {
                i++
                continue
            }
            val message = line.removePrefix(ERROR)
            var place: Place? = null
            var width = 1
            val notes = ArrayList<Note>()
            val details = ArrayList<String>()
            i++
            while (i < lines.size) {
                val next = lines[i]
                if (next.isEmpty() || next.startsWith(ERROR) || COUNT.matches(next)) break
                val arrow = ARROW.find(next)
                val note = NOTE_AT.find(next)
                when {
                    arrow != null || note != null -> {
                        val at = placeIn(next)!!.first
                        // The first arrow is the error's own place: in a macro's text, and then at each call.
                        val isOwn = arrow != null && place == null
                        if (isOwn) place = at else notes += Note(note?.groupValues?.get(1) ?: RattleBundle.message("output.in.the.macro.call"), at)
                        i++
                        // The excerpt: a bare margin, the line of source, and its underline.
                        var taken = 0
                        while (taken < 3 && i < lines.size && GUTTER.matches(lines[i])) {
                            if (isOwn) UNDERLINE.find(lines[i])?.let { width = it.groupValues[1].length }
                            i++
                            taken++
                        }
                    }
                    next.startsWith(DETAIL) -> {
                        details += next.removePrefix(DETAIL)
                        i++
                    }
                    next.startsWith("note: ") -> {
                        details += next
                        i++
                    }
                    else -> break
                }
            }
            found += Diagnostic(message, place, width, notes, details)
        }
        return found
    }

    /** One fact that a goal may use: an entry of its `known`, as `push : { result : ⊤; .. }`. */
    data class Fact(val name: String, val text: String)

    data class Goal(
        val name: String,
        /** The line of the statement that asks for it, from 1, where the compiler says it. */
        val line: Int?,
        val claim: String,
        /** Every fact that is printed above the goal and not taken back since. */
        val known: List<Fact>,
        val hints: List<String>,
    )

    /** Declarations that the compiler offers to paste, under a line like "answer each goal in proofs/, like this:". */
    data class Paste(val title: String, val text: String) {
        /** The file of the crate that the title names. */
        val path: String get() = if ("Invariants.antt" in title) "proofs/Invariants.antt" else "proofs/Lib.antt"

        companion object {
            /**
             * Whether a line of a message is followed by what to paste. The compiler ends such a line with
             * "like this:", or for the default tactic with "put this line in proofs/Lib.antt:".
             */
            fun isTitle(line: String): Boolean {
                val words = line.trimEnd()
                return words.endsWith("like this:") || (words.endsWith(":") && "put this line in proofs/" in words)
            }

            /** The pastes among a message's lines, where no goals are listed. */
            fun read(details: List<String>): List<Paste> {
                val found = ArrayList<Paste>()
                var open: Pair<String, StringBuilder>? = null
                fun close() {
                    open?.let { (title, text) -> found += Paste(title, text.toString().trimEnd('\n') + "\n") }
                    open = null
                }
                for (line in details) {
                    when {
                        open != null && (line.startsWith("  ") || line.isBlank()) ->
                            open!!.second.append(line.removePrefix("  ").trimEnd()).append('\n')
                        isTitle(line) -> {
                            close()
                            open = line.trim() to StringBuilder()
                        }
                        else -> close()
                    }
                }
                close()
                return found
            }
        }
    }

    class GoalReport(
        val function: String,
        /** Whether a tactic was asked and left these, and not that nothing answers them. */
        val tacticFailed: Boolean,
        /** What `Invariants.antt` gives: `given find : find-given`. */
        val givens: List<String>,
        val goals: List<Goal>,
        val notes: List<String>,
        val pastes: List<Paste>,
    ) {
        companion object {
            private val HEAD = Regex("^`(.+)` has goals that (its tactic doesn't prove|proofs/ doesn't answer)$")
            private val GOAL = Regex("^goal (\\S+?)(?:, line (\\d+))? : (.*)$")
            private val ENTRY = Regex("^  (\\S+) : .*$")
            private const val COMMENT = "  -- "
            private const val LOST = "  -- no longer known: "

            fun read(diagnostic: Diagnostic): GoalReport? {
                val head = HEAD.find(diagnostic.message) ?: return null
                val givens = ArrayList<String>()
                val goals = ArrayList<Goal>()
                val notes = ArrayList<String>()
                val pastes = ArrayList<Paste>()
                val known = ArrayList<Fact>()
                var entry: Pair<String, StringBuilder>? = null
                var paste: Pair<String, StringBuilder>? = null
                var hints: ArrayList<String>? = null

                fun closeEntry() {
                    entry?.let { (name, text) ->
                        known.removeAll { it.name == name }
                        known += Fact(name, text.toString())
                    }
                    entry = null
                }

                fun closePaste() {
                    paste?.let { (title, text) -> pastes += Paste(title, text.toString().trimEnd('\n') + "\n") }
                    paste = null
                }

                for (line in diagnostic.details) {
                    val goal = GOAL.find(line)
                    when {
                        paste != null && (line.startsWith("  ") || line.isBlank()) ->
                            paste!!.second.append(line.removePrefix("  ").trimEnd()).append('\n')
                        goal != null -> {
                            closeEntry()
                            closePaste()
                            hints = ArrayList()
                            goals += Goal(goal.groupValues[1], goal.groupValues[2].toIntOrNull(), goal.groupValues[3], known.toList(), hints)
                        }
                        line.startsWith("given ") -> givens += line.removePrefix("given ")
                        line.startsWith(LOST) -> {
                            closeEntry()
                            hints = null
                            val names = line.removePrefix(LOST).split(", ").map { it.trim() }
                            known.removeAll { it.name in names }
                        }
                        line.startsWith(COMMENT) -> {
                            closeEntry()
                            (hints ?: notes) += line.removePrefix(COMMENT)
                        }
                        // What lies deeper belongs to the entry above it: the ways of a branch.
                        line.startsWith("    ") && entry != null -> entry!!.second.append('\n').append(line.removePrefix("  "))
                        ENTRY.matches(line) -> {
                            closeEntry()
                            hints = null
                            entry = ENTRY.find(line)!!.groupValues[1] to StringBuilder(line.removePrefix("  "))
                        }
                        Paste.isTitle(line) -> {
                            closeEntry()
                            closePaste()
                            hints = null
                            paste = line.trim() to StringBuilder()
                        }
                        line.isNotBlank() -> {
                            closeEntry()
                            closePaste()
                            hints = null
                            notes += line.trim()
                        }
                    }
                }
                closeEntry()
                closePaste()
                return GoalReport(head.groupValues[1], head.groupValues[2].startsWith("its tactic"), givens, goals, notes, pastes)
            }
        }
    }
}
