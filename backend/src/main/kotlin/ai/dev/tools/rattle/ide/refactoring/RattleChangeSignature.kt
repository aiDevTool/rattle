package ai.dev.tools.rattle.ide.refactoring

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtMembers
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtPsiFactory
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtUseItem
import ai.dev.tools.rattle.resolve.RattleNamesValidator
import ai.dev.tools.rattle.resolve.RtImpls
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiReference
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.SmartPsiElementPointer
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.changeSignature.ChangeSignatureHandler
import com.intellij.refactoring.util.CommonRefactoringUtil

/** A parameter as a function is to have it: one that it had, by its place among them, or a new one. */
class RattleParameterChange(val old: Int, val name: String, val type: String, val default: String = "") {
    val isNew: Boolean get() = old < 0
}

/** What a function is to be called, take and give. `self` is no part of it: it stays as it is. */
class RattleSignature(val name: String, val parameters: List<RattleParameterChange>, val returnType: String) {
    /** How its head reads, for a function that has or has no `self`. */
    fun written(self: String?): String {
        val all = listOfNotNull(self) + parameters.map { "${it.name}: ${it.type}" }
        return "fn $name(${all.joinToString(", ")})" + if (returnType.isBlank()) "" else " -> ${returnType.trim()}"
    }

    companion object {
        fun of(function: RtFunction): RattleSignature = RattleSignature(
            function.name.orEmpty(),
            function.valueParameters.mapIndexed { index, parameter ->
                RattleParameterChange(index, (parameter.pattern as? RtBindingPat)?.name ?: parameter.pattern?.text.orEmpty(), parameter.typeElement?.text.orEmpty())
            },
            returnTypeOf(function),
        )

        fun returnTypeOf(function: RtFunction): String = function.returnType?.text?.removePrefix("->")?.trim().orEmpty()
    }
}

/**
 * Change Signature: a function's name, its parameters — their order, names and types, new ones and ones
 * taken away — and what it returns. Every call follows: its arguments are put in the new order, those of
 * the parameters that are gone are dropped, and a new parameter gets the value that was given for it.
 * A method of a trait changes together with the methods of the impls that stand for it.
 */
class RattleChangeSignatureHandler : ChangeSignatureHandler {
    override fun findTargetMember(element: PsiElement): PsiElement? {
        var place: PsiElement? = element
        while (place != null && place !is PsiFile) {
            for (reference in place.references) (reference.resolve() as? RtFunction)?.let { return it }
            if (place is RtFunction) return place
            // In a body, only a call names a function.
            if (place.node?.elementType === RtElementTypes.CALL_EXPR) {
                val called = Refactor.firstExpression(place)?.let { PsiTreeUtil.getChildOfType(it, RtPath::class.java) }?.reference?.resolve()
                if (called is RtFunction) return called
            }
            place = place.parent
        }
        return null
    }

    override fun getTargetNotFoundMessage(): String = RattleBundle.message("change.signature.the.caret.is.at.no.function.and")

    override fun invoke(project: Project, editor: Editor, file: PsiFile, dataContext: DataContext?) {
        val element = file.findElementAt(editor.caretModel.offset) ?: file.findElementAt((editor.caretModel.offset - 1).coerceAtLeast(0))
        val function = element?.let(::findTargetMember) as? RtFunction
            ?: return Refactor.fail(project, editor, TITLE, targetNotFoundMessage)
        change(project, editor, function)
    }

    override fun invoke(project: Project, elements: Array<out PsiElement>, dataContext: DataContext?) {
        val function = elements.firstOrNull() as? RtFunction ?: return
        change(project, dataContext?.let { CommonDataKeys.EDITOR.getData(it) }, function)
    }

    private fun change(project: Project, editor: Editor?, function: RtFunction) {
        val before = RattleSignature.of(function)
        val after = if (Refactor.isTest) {
            (changeInTests ?: error("no change is set for the test"))(before)
        } else {
            RattleChangeSignatureDialog(project, function, before).takeIf { it.showAndGet() }?.signature
        } ?: return
        try {
            RattleSignatureChanger(project, function, after).run()
        } catch (refusal: RattleSignatureRefusal) {
            if (editor != null) Refactor.fail(project, editor, TITLE, refusal.message.orEmpty())
            else CommonRefactoringUtil.showErrorMessage(TITLE, refusal.message, null, project)
        }
    }

    companion object {
        val TITLE: String get() = RattleBundle.message("change.signature.change.signature")

        /** What a test asks for in place of the dialog. */
        @JvmField var changeInTests: ((RattleSignature) -> RattleSignature?)? = null
    }
}

class RattleSignatureRefusal(message: String) : Exception(message)

/** A list in brackets as its entries: each with the comments before it, and the line comment that ends it. */
internal class RattleEntries(list: PsiElement) {
    class Entry(val text: String, val tail: String = "")

    val range: TextRange = list.textRange
    val entries = ArrayList<Entry>()

    /** Where each entry starts in the file. */
    val starts = ArrayList<Int>()
    private val open: String
    private val close: String
    private val isBroken: Boolean
    private val indent: String
    private val closingIndent: String

    init {
        val kids = list.node.getChildren(null).toList()
        open = kids.first().text
        close = kids.last().text
        val inner = kids.subList(1, kids.size - 1)
        isBroken = inner.firstOrNull()?.let { it.elementType === RtTokens.WHITE_SPACE && '\n' in it.text } == true
        val file = list.containingFile.text
        fun indentAt(offset: Int): String {
            val start = file.lastIndexOf('\n', offset - 1) + 1
            return file.substring(start, offset).takeWhile { it == ' ' || it == '\t' }
        }
        closingIndent = indentAt(range.startOffset)
        var current = ArrayList<com.intellij.lang.ASTNode>()
        fun flush() {
            val nodes = current.dropWhile { it.elementType === RtTokens.WHITE_SPACE }.dropLastWhile { it.elementType === RtTokens.WHITE_SPACE }
            current = ArrayList()
            if (nodes.isEmpty()) return
            if (nodes.all { it.elementType in RtTokens.COMMENTS }) {
                // Comments after the last entry stay with it.
                val last = entries.removeLastOrNull() ?: return
                entries += Entry(last.text, listOf(last.tail, nodes.joinToString(" ") { it.text }).filter { it.isNotEmpty() }.joinToString(" "))
                return
            }
            val tail = nodes.last().takeIf { it.elementType === RtTokens.LINE_COMMENT && nodes.size > 1 }
            val body = if (tail != null) nodes.dropLast(1).dropLastWhile { it.elementType === RtTokens.WHITE_SPACE } else nodes
            starts += body.first().startOffset
            entries += Entry(file.substring(body.first().startOffset, body.last().textRange.endOffset), tail?.text.orEmpty())
        }
        for (node in inner) {
            if (node.elementType === RtTokens.COMMA) flush() else current += node
        }
        flush()
        indent = starts.firstOrNull()?.takeIf { isBroken }?.let(::indentAt) ?: (closingIndent + "    ")
    }

    fun written(entries: List<Entry>): String {
        if (entries.isEmpty()) return open + close
        if (!isBroken && entries.none { it.tail.isNotEmpty() || it.text.trimStart().startsWith("//") }) {
            return open + entries.joinToString(", ") { it.text } + close
        }
        return open + "\n" + entries.joinToString("\n") { indent + it.text + "," + if (it.tail.isEmpty()) "" else " " + it.tail } + "\n" + closingIndent + close
    }
}

/** Works out what a change of a function's signature touches, refuses what it can't keep right, and makes the change. */
class RattleSignatureChanger(private val project: Project, private val function: RtFunction, private val after: RattleSignature) {
    private val before = RattleSignature.of(function)
    private val beforeTypes = function.valueParameters.map { it.typeElement?.text.orEmpty() }
    private val pointers = SmartPointerManager.getInstance(project)

    private fun refuse(message: String): Nothing = throw RattleSignatureRefusal(message)

    private fun spaceless(text: String): String = text.filterNot { it.isWhitespace() }

    /** The function with the methods that have to agree with it: a trait's method and the impls' methods for it. */
    private fun family(): List<RtFunction> {
        val root = RtImpls.superMember(function) as? RtFunction ?: function
        if ((root.parent as? RtMembers)?.parent !is RtTraitItem) return listOf(function)
        return (listOf(root) + RtImpls.implementations(root).filterIsInstance<RtFunction>()).distinct()
    }

    /** What happens to one function of the family. */
    private class Member(val function: SmartPsiElementPointer<RtFunction>) {
        /** For each parameter to come: the place of the old one with the type to give it, if another, or the text of a new one. */
        val parameters = ArrayList<Triple<Int, String?, String>>()
        var returnType: String? = null
        val renames = ArrayList<Pair<SmartPsiElementPointer<RtBindingPat>, String>>()
        val references = ArrayList<PsiReference>()
        var changesList = false
    }

    private class Call(val arguments: SmartPsiElementPointer<PsiElement>, val fixed: Int, val inFamily: Boolean, val offset: Int)

    fun run() {
        check()
        val family = family()
        for (member in family) {
            if (member.containingFile !is RtFile || !member.isPhysical) refuse(RattleBundle.message("change.signature.is.written.by.a.macro.and.cant", member.name))
        }
        val reordered = after.parameters.map { it.old } != before.parameters.indices.toList()
        val members = ArrayList<Member>()
        val calls = ArrayList<Call>()
        val parameterReferences = ArrayList<Pair<PsiReference, String>>()
        val seen = HashSet<PsiElement>()
        for (function in family) {
            val member = Member(pointers.createSmartPsiElementPointer(function))
            members += member
            val own = function.valueParameters
            if (own.size != before.parameters.size) refuse(RattleBundle.message("change.signature.in.takes.parameters.and.not", function.name, function.containingFile.name, own.size, before.parameters.size))
            val taken = Refactor.identifiers(function) - before.parameters.map { it.name }.toSet()
            for (parameter in after.parameters) {
                if (parameter.isNew) {
                    if (parameter.name in taken) refuse(RattleBundle.message("change.signature.is.a.name.that.already.uses", parameter.name, function.name))
                    member.parameters += Triple(-1, null, "${RtPsiFactory.spell(parameter.name)}: ${parameter.type.trim()}")
                    member.changesList = true
                    continue
                }
                val old = own[parameter.old]
                val oldName = before.parameters[parameter.old].name
                val binding = (old.pattern as? RtBindingPat)?.takeIf { it.name == oldName }
                if (parameter.name != oldName && binding != null) {
                    if (parameter.name in taken) refuse(RattleBundle.message("change.signature.is.a.name.that.already.uses", parameter.name, function.name))
                    member.renames += pointers.createSmartPsiElementPointer(binding) to parameter.name
                    for (reference in ReferencesSearch.search(binding, LocalSearchScope(function)).findAll()) parameterReferences += reference to parameter.name
                } else if (parameter.name != oldName && function === this.function) {
                    refuse(RattleBundle.message("change.signature.the.parameter.is.a.pattern.and.cant", old.pattern?.text))
                }
                val isRetyped = spaceless(parameter.type) != spaceless(beforeTypes[parameter.old]) &&
                    spaceless(old.typeElement?.text.orEmpty()) == spaceless(beforeTypes[parameter.old])
                member.parameters += Triple(parameter.old, parameter.type.trim().takeIf { isRetyped }, "")
                if (isRetyped) member.changesList = true
            }
            if (reordered) member.changesList = true
            // A parameter that goes must not be read any more.
            for ((index, parameter) in own.withIndex()) {
                if (after.parameters.any { it.old == index }) continue
                val bindings = PsiTreeUtil.findChildrenOfType(parameter, RtBindingPat::class.java) + listOfNotNull(parameter.pattern as? RtBindingPat)
                for (binding in bindings.distinct()) {
                    if (ReferencesSearch.search(binding, LocalSearchScope(function)).findFirst() != null) {
                        refuse(
                            if (family.size > 1) RattleBundle.message("change.signature.the.parameter.is.still.used.in.of", binding.name, function.name, function.containingFile.name)
                            else RattleBundle.message("change.signature.the.parameter.is.still.used.in", binding.name, function.name),
                        )
                    }
                }
            }
            if (spaceless(after.returnType) != spaceless(before.returnType) &&
                spaceless(RattleSignature.returnTypeOf(function)) == spaceless(before.returnType)
            ) {
                member.returnType = after.returnType.trim()
            }
            for (reference in ReferencesSearch.search(function, function.useScope).findAll()) {
                val element = reference.element
                if (element.containingFile !is RtFile || !element.isPhysical || !seen.add(element)) continue
                member.references += reference
                if (!reordered) continue
                if (PsiTreeUtil.getParentOfType(element, RtUseItem::class.java) != null) continue
                val call = callOf(element) ?: refuse(
                    RattleBundle.message("change.signature.is.used.without.being.called.in.and", function.name, element.containingFile.name),
                )
                if (Refactor.inMacroText(call)) refuse(RattleBundle.message("change.signature.is.called.in.the.text.of.a", function.name, call.containingFile.name))
                val arguments = call.node.findChildByType(RtElementTypes.VALUE_ARGUMENT_LIST)?.psi ?: continue
                // `Type::method(value, ..)` gives `self` first.
                val fixed = if (function.isMethod && call.node.elementType === RtElementTypes.CALL_EXPR) 1 else 0
                val given = RattleEntries(arguments).entries.size - fixed
                if (given != before.parameters.size) {
                    refuse(RattleBundle.message("change.signature.a.call.of.in.gives.arguments.and", function.name, call.containingFile.name, given, before.parameters.size))
                }
                val inFamily = family.any { PsiTreeUtil.isAncestor(it, call, true) }
                if (!inFamily) {
                    after.parameters.firstOrNull { it.isNew && it.default.isBlank() }?.let {
                        refuse(RattleBundle.message("change.signature.is.called.and.the.new.parameter.has", function.name, it.name))
                    }
                }
                calls += Call(pointers.createSmartPsiElementPointer(arguments), fixed, inFamily, arguments.textRange.startOffset)
            }
        }
        val files = (family.map { it.containingFile } + members.flatMap { m -> m.references.map { it.element.containingFile } }).distinct()
        if (!CommonRefactoringUtil.checkReadOnlyStatus(project, files, false)) return

        val documents = PsiDocumentManager.getInstance(project)
        WriteCommandAction.runWriteCommandAction(project, RattleChangeSignatureHandler.TITLE, null, {
            // The names first, through the tree: a reference knows how it is to be written anew.
            for ((reference, name) in parameterReferences) reference.handleElementRename(name)
            for (member in members) for ((binding, name) in member.renames) binding.element?.setName(name)
            if (after.name != before.name) {
                for (member in members) for (reference in member.references) reference.handleElementRename(after.name)
                for (member in members) member.function.element?.setName(after.name)
            }
            for (file in files) documents.getDocument(file)?.let(documents::doPostponedOperationsAndUnblockDocument)
            documents.commitAllDocuments()

            // Then the lists, as text: the innermost first, so that a call in an argument goes along with it.
            for (call in calls.sortedByDescending { it.offset }) {
                val arguments = call.arguments.element ?: continue
                val entries = RattleEntries(arguments)
                val given = entries.entries
                val next = given.take(call.fixed) + after.parameters.map {
                    if (it.isNew) RattleEntries.Entry(if (call.inFamily) RtPsiFactory.spell(it.name) else it.default.trim())
                    else given[call.fixed + it.old]
                }
                replace(arguments.containingFile, entries.range, entries.written(next))
            }
            for (member in members) {
                val function = member.function.element ?: continue
                val list = function.parameterList
                // The end first: what comes before it keeps its place.
                val returned = member.returnType
                if (returned != null && list != null) {
                    val old = function.returnType
                    when {
                        old != null && returned.isEmpty() -> {
                            val from = list.textRange.endOffset
                            replace(function.containingFile, TextRange(from, old.textRange.endOffset), "")
                        }
                        old != null -> replace(function.containingFile, old.textRange, "-> $returned")
                        returned.isNotEmpty() -> replace(function.containingFile, TextRange.from(list.textRange.endOffset, 0), " -> $returned")
                    }
                }
                val now = member.function.element?.parameterList ?: continue
                if (!member.changesList) continue
                val entries = RattleEntries(now)
                val fixed = if (member.function.element?.selfParameter != null) 1 else 0
                val own = member.function.element!!.valueParameters
                val next = entries.entries.take(fixed) + member.parameters.map { (old, type, text) ->
                    if (old < 0) return@map RattleEntries.Entry(text)
                    val entry = entries.entries[fixed + old]
                    val typed = own[old].typeElement
                    if (type == null || typed == null) return@map entry
                    val start = entries.starts[fixed + old]
                    val range = typed.textRange.shiftLeft(start)
                    RattleEntries.Entry(entry.text.replaceRange(range.startOffset, range.endOffset, type), entry.tail)
                }
                replace(now.containingFile, entries.range, entries.written(next))
            }
        }, *files.toTypedArray())
    }

    private fun replace(file: PsiFile, range: TextRange, text: String) {
        val documents = PsiDocumentManager.getInstance(project)
        val document = documents.getDocument(file) ?: return
        document.replaceString(range.startOffset, range.endOffset, text)
        documents.commitDocument(document)
    }

    /** What is wrong with the signature that is asked for, whatever the code. */
    private fun check() {
        problem(project, function, after)?.let(::refuse)
        for (parameter in after.parameters) {
            if (!parameter.isNew && parameter.old !in before.parameters.indices) refuse(RattleBundle.message("change.signature.has.no.parameter", function.name, parameter.old + 1))
        }
        val kept = after.parameters.filter { !it.isNew }.map { it.old }
        if (kept.size != kept.toSet().size) refuse(RattleBundle.message("change.signature.a.parameter.of.is.given.two.places", function.name))
    }

    /** The call that a name of the function stands in, as what is called. */
    private fun callOf(element: PsiElement): PsiElement? {
        if (element.node.elementType === RtElementTypes.METHOD_CALL_EXPR) return element
        var path: PsiElement = element
        while (path.parent is RtPath) path = path.parent
        val expression = path.parent?.takeIf { it.node.elementType === RtElementTypes.PATH_EXPR } ?: return null
        val call = expression.parent?.takeIf { it.node.elementType === RtElementTypes.CALL_EXPR } ?: return null
        return call.takeIf { Refactor.firstExpression(it) === expression }
    }

    companion object {
        /** Why a signature can't be written, if it can't. */
        fun problem(project: Project, function: RtFunction, signature: RattleSignature): String? {
            val names = RattleNamesValidator()
            fun isName(name: String) = names.isIdentifier(name, project) && !names.isKeyword(name, project) && !name.startsWith("'")
            if (!isName(signature.name)) return RattleBundle.message("change.signature.is.no.name.for.a.function", signature.name)
            val before = RattleSignature.of(function)
            val seen = HashSet<String>()
            for (parameter in signature.parameters) {
                val isKept = !parameter.isNew && before.parameters.getOrNull(parameter.old)?.name == parameter.name
                if (!isKept && (!isName(parameter.name) || parameter.name == "self")) return RattleBundle.message("change.signature.is.no.name.for.a.parameter", parameter.name)
                if (!seen.add(parameter.name)) return RattleBundle.message("change.signature.two.parameters.are.named", parameter.name)
                if (parameter.type.isBlank()) return RattleBundle.message("change.signature.the.parameter.has.no.type", parameter.name)
            }
            fun isType(text: String) =
                PsiTreeUtil.findChildOfType(RtPsiFactory.createFile(project, "type T = $text;"), PsiErrorElement::class.java) == null
            signature.parameters.firstOrNull { !isType(it.type) }?.let { return RattleBundle.message("change.signature.is.no.type", it.type) }
            if (signature.returnType.isNotBlank() && !isType(signature.returnType)) return RattleBundle.message("change.signature.is.no.type", signature.returnType)
            for (parameter in signature.parameters) {
                if (parameter.default.isBlank()) continue
                val value = RtPsiFactory.createFile(project, "fn f() { g(${parameter.default}); }")
                val arguments = PsiTreeUtil.findChildrenOfType(value, PsiElement::class.java).firstOrNull { it.node.elementType === RtElementTypes.VALUE_ARGUMENT_LIST }
                val count = arguments?.node?.getChildren(RtElementTypes.EXPRESSIONS)?.size
                if (PsiTreeUtil.findChildOfType(value, PsiErrorElement::class.java) != null || count != 1) return RattleBundle.message("change.signature.is.no.value", parameter.default)
            }
            return null
        }
    }
}
