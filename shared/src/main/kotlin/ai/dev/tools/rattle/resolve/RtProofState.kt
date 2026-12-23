package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.antt.psi.AnttElementTypes
import ai.dev.tools.rattle.antt.psi.AnttNameRef
import ai.dev.tools.rattle.antt.resolve.AnttBinders
import ai.dev.tools.rattle.lang.RattleSharedBundle
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtSelfParameter
import ai.dev.tools.rattle.types.RtClauseView
import ai.dev.tools.rattle.types.RtTy
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil

/**
 * What a proof reads off the record that the build hands it. An invariant is `loop-x = λ now. ..`, and
 * `now.count` there is the function's variable `count` at the loop; a goal's answer is `λ known. ..`, and
 * `known.args.limit` is the parameter `limit`. After a variable come the words of a reference, as in
 * `now.readings.now`, and the fields of its type, as in `now.self.old.received`.
 *
 * The build names the other steps of `known` by rules of its own, and those are left alone here, but for
 * the loops, the `prove!` and the `requires`.
 */
object RtProofState {
    private const val ARGS = "args"
    private const val ITERATOR = "-iterator"
    private const val INVARIANT = "invariant"
    private val VIEWS = setOf(RtClauseView.NOW, RtClauseView.OLD, RtClauseView.NEW)

    /** A name that can follow, with what it names and what is said of it in a list. */
    class Member(val name: String, val element: PsiElement?, val note: String?)

    /** Where a path of names has led: to these places of the code, whose value has this type. */
    private class Point(val targets: List<PsiElement>, val type: RtTy?, val members: () -> List<Member>)

    private class Record(val function: RtFunction, val loop: PsiElement?)

    /** The names from the record's variable to [ref], if [ref] is read off a record of the build's. */
    private fun chain(ref: AnttNameRef): List<AnttNameRef>? {
        val chain = generateSequence(ref) { it.qualifier }.toList().asReversed()
        return chain.takeIf { it.size >= 2 }
    }

    private fun loopNamed(function: RtFunction, field: String): PsiElement? {
        val name = field.removePrefix(RtProofs.LOOP).substringBefore('-')
        return RtProofs.loops(function).firstOrNull { it.first == name }?.second
    }

    /**
     * The functions whose record a variable is, with the loop that it is the state of. The variable is the
     * `now` of `loop-x = λ now. ..`, the `known` of `returns = λ known. ..`, a parameter of an answer, as the
     * `it` of `find-returns g it = ..`, or another name for a loop's state, as in `let now = it.loop-x in ..`.
     */
    private fun records(head: AnttNameRef, depth: Int = 0): List<Record> {
        val binder = AnttBinders.binder(head) ?: return emptyList()
        if (binder === head || depth > 4) return emptyList()
        val before = PsiTreeUtil.prevVisibleLeaf(binder)?.text
        if (before == "let") {
            if (PsiTreeUtil.nextVisibleLeaf(binder)?.text != "=") return emptyList()
            // `let now = it.loop-x in`
            var last = PsiTreeUtil.nextVisibleLeaf(PsiTreeUtil.nextVisibleLeaf(binder) ?: return emptyList())?.parent as? AnttNameRef ?: return emptyList()
            val first = last
            while (true) {
                val dot = PsiTreeUtil.nextLeaf(last)?.takeIf { it.text == "." } ?: break
                last = PsiTreeUtil.nextLeaf(dot)?.parent as? AnttNameRef ?: break
            }
            if (last === first || last.qualifier?.qualifier != null || PsiTreeUtil.nextVisibleLeaf(last)?.text != "in") return emptyList()
            val field = last.referenceName.takeIf { it.startsWith(RtProofs.LOOP) } ?: return emptyList()
            return records(first, depth + 1).mapNotNull { record -> loopNamed(record.function, field)?.let { Record(record.function, it) } }
        }
        val definition = RtProofs.definitionAround(binder) ?: return emptyList()
        var field: String? = null
        if (before == "λ") {
            val lambda = PsiTreeUtil.prevVisibleLeaf(binder) ?: return emptyList()
            val equals = PsiTreeUtil.prevVisibleLeaf(lambda)?.takeIf { it.text == "=" } ?: return emptyList()
            field = (PsiTreeUtil.prevVisibleLeaf(equals)?.parent as? AnttNameRef)?.referenceName?.takeIf { it.startsWith(RtProofs.LOOP) }
        } else {
            // A parameter of the answer stands before its `=`.
            var clause: PsiElement? = null
            var parent = binder.parent
            while (parent != null && parent !is PsiFile) {
                if (parent.node.elementType === AnttElementTypes.CLAUSE) clause = parent
                parent = parent.parent
            }
            clause ?: return emptyList()
            val head = clause.containingFile.text.substring(clause.textRange.startOffset, binder.textRange.startOffset)
            if ('=' in head || '(' in head) return emptyList()
        }
        return RtProofs.functions(definition).map { function -> Record(function, field?.let { loopNamed(function, it) }) }
    }

    /**
     * For a name that is read off what a goal knows, as `known.push.ensures`: the functions whose record
     * the first name is, and the names between it and this one. Nothing for a loop's state.
     */
    fun knownChain(ref: AnttNameRef): Pair<List<RtFunction>, List<String>>? {
        val chain = chain(ref) ?: return null
        val functions = records(chain.first()).filter { it.loop == null }.map { it.function }.distinct()
        if (functions.isEmpty()) return null
        return functions to chain.drop(1).dropLast(1).map { it.referenceName }
    }

    private fun bindings(function: RtFunction): List<RtBindingPat> =
        PsiTreeUtil.findChildrenOfType(function, RtBindingPat::class.java).filter {
            it.isDeclaration && PsiTreeUtil.getParentOfType(it, RtFunction::class.java) === function
        }

    private fun parameters(function: RtFunction): List<RtBindingPat> {
        val list = function.parameterList ?: return emptyList()
        return bindings(function).filter { PsiTreeUtil.isAncestor(list, it, true) }
    }

    /** The variables that the code has at a loop, or anywhere in the function for a goal. */
    private fun variables(record: Record, context: RtResolveContext): Map<String, List<PsiElement>> {
        val found = LinkedHashMap<String, MutableList<PsiElement>>()
        val loop = record.loop
        if (loop != null) {
            val body = loop.node.getChildren(null).lastOrNull { it.elementType === RtElementTypes.BLOCK }?.psi ?: loop
            for ((name, elements) in RtLexicalScope.visible(body, RtNamespace.VALUES_ONLY, context)) {
                val variable = elements.firstOrNull { it is RtBindingPat || it is RtSelfParameter } ?: continue
                if (PsiTreeUtil.isAncestor(record.function, variable, true)) found.getOrPut(name) { ArrayList() } += variable
            }
        } else {
            for (binding in bindings(record.function)) binding.name?.let { found.getOrPut(it) { ArrayList() } += binding }
        }
        record.function.selfParameter?.let { found.getOrPut("self") { ArrayList() } += it }
        return found
    }

    private fun value(targets: List<PsiElement>, place: PsiElement, context: RtResolveContext): Point {
        val type = targets.firstOrNull()?.let { RtTyping.typeOfDeclaration(it, context) }
        return typed(targets, type, place, context)
    }

    private fun typed(targets: List<PsiElement>, type: RtTy?, place: PsiElement, context: RtResolveContext): Point = Point(targets, type) {
        val found = ArrayList<Member>()
        if (type != null) {
            val seen = RtClauseView.ofVariable(type)
            for (word in seen.suffixes) found += Member(word, null, seen.type)
            if (seen.suffixes.isEmpty()) {
                for (field in RtTyping.fields(type, place, context)) {
                    if (field.element != null) found += Member(field.name, field.element, RtClauseView.of(field.type) ?: field.type.render())
                }
            }
        }
        found
    }

    private fun step(point: Point, name: String, place: PsiElement, context: RtResolveContext): Point? {
        val type = point.type ?: return null
        // A `&pin const` holds the plain reference, as its `reference`.
        if (type is RtTy.Ref && type.isPinned && !type.isMutable && name == RtClauseView.REFERENCE) {
            return typed(emptyList(), RtTy.Ref(type.inner), place, context)
        }
        if (type is RtTy.Ref && name in RtClauseView.suffixes(type)) return typed(emptyList(), type.inner, place, context)
        if (name in VIEWS && type is RtTy.Ref) return null
        val field = RtTyping.fields(type, place, context).firstOrNull { it.name == name && it.element != null } ?: return null
        return typed(listOfNotNull(field.element), field.type, place, context)
    }

    private fun start(record: Record, context: RtResolveContext): Point {
        val function = record.function
        return Point(emptyList(), null) {
            val found = ArrayList<Member>()
            found += Member(ARGS, function.parameterList, RattleSharedBundle.message("proof.state.the.arguments.at.the.call"))
            for ((name, elements) in variables(record, context)) {
                val variable = elements.first()
                val type = RtTyping.typeOfDeclaration(variable, context)
                found += Member(name, variable, RtClauseView.ofVariable(type).type ?: type.takeIf { it.isKnown }?.render())
            }
            found
        }
    }

    private fun first(record: Record, name: String, isLast: Boolean, context: RtResolveContext): Point? {
        val function = record.function
        if (name == ARGS) {
            return Point(listOfNotNull(function.parameterList), null) {
                val found = parameters(function).mapNotNull { parameter ->
                    parameter.name?.let { Member(it, parameter, RtClauseView.ofVariable(RtTyping.typeOfBinding(parameter, context)).type) }
                }
                found + listOfNotNull(function.selfParameter?.let { Member("self", it, null) })
            }
        }
        val variables = variables(record, context)
        variables[name]?.let { return value(it, function, context) }
        if (!isLast) return null
        if (name == INVARIANT && record.loop != null) {
            // What the loop's turns keep: the field of the function's invariants.
            val fields = RtProofs.invariants(record.loop).filter { '-' !in it.referenceName.removePrefix(RtProofs.LOOP) }
            if (fields.isNotEmpty()) return Point(fields, null) { emptyList() }
        }
        // The rest names a step, and so ends the path.
        val targets: List<PsiElement> = when {
            name.endsWith(ITERATOR) -> variables[name.removeSuffix(ITERATOR)].orEmpty().filter { variable ->
                PsiTreeUtil.findFirstParent(variable) { RtProofs.isLoop(it) }?.node?.elementType === RtElementTypes.FOR_EXPR
            }
            name.startsWith(RtProofs.LOOP) -> {
                val loop = name.removePrefix(RtProofs.LOOP).substringBefore('-')
                RtProofs.loops(function).filter { it.first == loop }.map { it.third }
            }
            name == "prove" -> PsiTreeUtil.findChildrenOfType(function, PsiElement::class.java)
                .filter { it.node?.elementType === RtElementTypes.PROVE_EXPR }.take(1)
            name == "requires" -> function.clauses.filter { it.keyword == "requires" }
            else -> emptyList()
        }
        return if (targets.isEmpty()) null else Point(targets, null) { emptyList() }
    }

    private fun walk(record: Record, names: List<String>, context: RtResolveContext): Point? {
        if (names.isEmpty()) return start(record, context)
        if (names.size > 1 && names[0].startsWith(RtProofs.LOOP) && record.loop == null) {
            // `known.loop-x.count` is the variable as the loop's last turn left it.
            val loop = loopNamed(record.function, names[0]) ?: return null
            return walk(Record(record.function, loop), names.drop(1), context)
        }
        var point = first(record, names[0], names.size == 1, context) ?: return null
        var rest = names.drop(1)
        if (names[0] == ARGS && rest.isNotEmpty()) {
            val function = record.function
            val parameter: PsiElement = (if (rest[0] == "self") function.selfParameter else parameters(function).firstOrNull { it.name == rest[0] })
                ?: return null
            point = value(listOf(parameter), function, context)
            rest = rest.drop(1)
        }
        for (name in rest) point = step(point, name, record.function, context) ?: return null
        return point
    }

    /** What a name that is read off a record of the build's means in the code of the function. */
    fun targets(ref: AnttNameRef): List<PsiElement> {
        val chain = chain(ref) ?: return emptyList()
        val records = records(chain[0])
        if (records.isEmpty()) return emptyList()
        val names = chain.drop(1).map { it.referenceName }
        val context = RtResolveContext()
        return records.flatMap { walk(it, names, context)?.targets.orEmpty() }.distinct()
    }

    /** The names that can stand where [ref] does, after the dot of a record of the build's. */
    fun members(ref: AnttNameRef): List<Member> {
        val chain = chain(ref) ?: return emptyList()
        val records = records(chain[0])
        val names = chain.subList(1, chain.size - 1).map { it.referenceName }
        val context = RtResolveContext()
        return records.flatMap { walk(it, names, context)?.members?.invoke().orEmpty() }.distinctBy { it.name }
    }

    /** The names that can follow a variable and the [path] after it in a clause: `old` and `new`, and then the fields. */
    fun membersOf(variable: PsiElement, path: List<String>): List<Member> {
        val context = RtResolveContext()
        var point = value(listOf(variable), variable, context)
        for (name in path) point = step(point, name, variable, context) ?: return emptyList()
        return point.members()
    }

    /** The files of the proofs that may read a variable of a function off its records. */
    fun filesReading(variable: PsiElement): List<PsiFile> {
        val function = PsiTreeUtil.getParentOfType(variable, RtFunction::class.java) ?: return emptyList()
        return RtProofs.of(function).map { it.containingFile }.distinct()
    }
}
