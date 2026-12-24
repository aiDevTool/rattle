package ai.dev.tools.rattle.ide.inspections

import ai.dev.tools.rattle.antt.lexer.AnttLexer
import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtAnttBlock
import ai.dev.tools.rattle.psi.RtAttribute
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtClause
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtExternBlock
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.macros.RtMacroExpansions
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtItemsOwner
import ai.dev.tools.rattle.psi.RtMacroCall
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtStaticItem
import ai.dev.tools.rattle.psi.RtStructItem
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.PsiTreeUtil

/** A token of AnTT text: its type, its text and where it stands in the text. */
class AnttToken(val type: IElementType, val text: String, val start: Int) {
    val range: TextRange get() = TextRange(start, start + text.length)
}

internal object AnttText {
    /** The tokens of AnTT text, without its spaces and comments. */
    fun tokens(text: CharSequence): List<AnttToken> {
        val tokens = ArrayList<AnttToken>()
        val lexer = AnttLexer()
        lexer.start(text, 0, text.length, 0)
        while (true) {
            val type = lexer.tokenType ?: break
            if (type !== TokenType.WHITE_SPACE && type !in AnttTokens.COMMENTS) {
                tokens.add(AnttToken(type, text.subSequence(lexer.tokenStart, lexer.tokenEnd).toString(), lexer.tokenStart))
            }
            lexer.advance()
        }
        return tokens
    }
}

/** Replaces the text that a problem marks with [replacement]. */
class ReplaceTextFix(private val replacement: String, private val name: String) : LocalQuickFix {
    override fun getFamilyName(): String = name

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val element = descriptor.psiElement ?: return
        val document = element.containingFile.viewProvider.document ?: return
        val range = (descriptor.textRangeInElement ?: TextRange(0, element.textLength)).shiftRight(element.textRange.startOffset)
        document.replaceString(range.startOffset, range.endOffset, replacement)
    }
}

/**
 * AnTT's signs have no ASCII spelling: `->` is an ordinary name there, and so is `<=`. This marks the
 * spellings that Rattle's and AnTT's own libraries never use as names, in AnTT files and in clauses.
 */
class AnttAsciiSignInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        val file = holder.file
        if (file !is AnttFile && file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                val type = element.node?.elementType ?: return
                if (type === AnttTokens.NAME) {
                    val sign = SIGNS[element.text] ?: return
                    holder.registerProblem(element, message(element.text, sign), fix(sign))
                } else if (type === RtTokens.ANTT_CODE) {
                    for (token in AnttText.tokens(element.node.chars)) {
                        val sign = SIGNS[token.text]?.takeIf { token.type === AnttTokens.NAME } ?: continue
                        holder.registerProblem(element, token.range, message(token.text, sign), fix(sign))
                    }
                }
            }
        }
    }

    private fun message(written: String, sign: String): String = RattleBundle.message("inspections.antt.reads.as.a.name.its.sign", written, sign)

    private fun fix(sign: String): LocalQuickFix = ReplaceTextFix(sign, RattleBundle.message("inspections.replace.with", sign))

    companion object {
        val SIGNS: Map<String, String> = mapOf(
            "->" to "→", "<-" to "←", "|->" to "↦", "=>" to "↦", "<=" to "≤", ">=" to "≥", "/=" to "≢",
            "<->" to "↔", "::" to "∷", "/\\" to "×", "\\/" to "⊎",
        )
    }
}

/** A clause of several lines has to start below its `{`. */
class RattleClauseLayoutInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is RtAnttBlock || element.parent !is RtClause) return
                val code = element.code ?: return
                val range = firstLine(code.text) ?: return
                holder.registerProblem(code, range, RattleBundle.message("inspections.a.clause.of.several.lines.has.to"), MoveBelowBraceFix())
            }
        }
    }

    private class MoveBelowBraceFix : LocalQuickFix {
        override fun getFamilyName(): String = RattleBundle.message("inspections.move.the.text.below.the.brace")

        override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
            val code = descriptor.psiElement ?: return
            val document = code.containingFile.viewProvider.document ?: return
            val text = code.text
            val range = firstLine(text) ?: return
            // It goes where the lines after it begin.
            val next = text.substring(range.endOffset).lines().drop(1).firstOrNull { it.isNotBlank() } ?: return
            val indent = next.takeWhile { it == ' ' }
            document.replaceString(code.textRange.startOffset, code.textRange.startOffset + range.startOffset, "\n" + indent)
        }
    }

    companion object {
        /** The text that shares the line of `{`, if the clause has more lines with text. */
        fun firstLine(code: String): TextRange? {
            val end = code.indexOf('\n')
            if (end < 0 || code.substring(end).isBlank()) return null
            val start = code.indexOfFirst { !it.isWhitespace() }
            return if (start in 0 until end) TextRange(start, code.substring(0, end).trimEnd().length) else null
        }
    }
}

/** What Rust has and Rattle refuses: `static mut`, `asm!`, `include_bytes!`, `extern "system"` and so on. */
class RattleMissingFeatureInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                when {
                    element is RtStaticItem -> {
                        val inExtern = PsiTreeUtil.getParentOfType(element, RtExternBlock::class.java) != null
                        val keyword = element.node.findChildByType(RtTokens.STATIC)?.psi ?: element
                        if (inExtern) {
                            holder.registerProblem(keyword, RattleBundle.message("inspections.rattle.refuses.a.static.in.an.extern"))
                        } else if (element.isMutable) {
                            val mut = element.node.findChildByType(RtTokens.MUT)?.psi ?: keyword
                            holder.registerProblem(mut, RattleBundle.message("inspections.rattle.has.no.static.mut"))
                        }
                    }
                    element is RtPath && isMacroName(element) -> {
                        val name = element.referenceName
                        if (name in MACROS) holder.registerProblem(element, RattleBundle.message("inspections.rattle.has.no", name))
                    }
                    element.node?.elementType === RtElementTypes.EXTERN_ABI -> {
                        val abi = element.node.findChildByType(RtTokens.STRING_LITERALS)?.psi
                        if (abi != null && abi.text.trim('"') == "system") holder.registerProblem(abi, RattleBundle.message("inspections.rattle.refuses.extern.system"))
                    }
                    element is RtAttribute -> attribute(element)
                }
            }

            private fun attribute(attribute: RtAttribute) {
                val name = attribute.attributeName ?: return
                if (name == "link") {
                    holder.registerProblem(attribute, RattleBundle.message("inspections.rattle.refuses.link"))
                    return
                }
                if (name != "repr") return
                val arguments = (attribute.meta as? ai.dev.tools.rattle.psi.RtMeta)?.arguments ?: return
                val words = WORD.findAll(arguments.text).map { it.value }.toList()
                if ("packed" in words) holder.registerProblem(attribute, RattleBundle.message("inspections.rattle.has.no.repr.packed"))
                if (attribute.parent is RtEnumItem) {
                    val refused = words.firstOrNull { it == "C" || it == "u128" || it == "i128" } ?: return
                    holder.registerProblem(attribute, RattleBundle.message("inspections.rattle.has.no.repr.on.an.enum", refused))
                }
            }
        }
    }

    private fun isMacroName(path: RtPath): Boolean {
        val owner = path.parent
        val isCall = owner is RtMacroCall || owner?.node?.elementType === RtElementTypes.MACRO_EXPR
        return isCall && path.nextSibling?.let { PsiTreeUtil.skipWhitespacesForward(path)?.node?.elementType === RtTokens.BANG } == true
    }

    private companion object {
        val MACROS = setOf("asm", "global_asm", "include_bytes")
        val WORD = Regex("[A-Za-z_][A-Za-z_0-9]*")
    }
}

/** An impl of a trait can't add clauses: they go on the trait's method. */
class RattleImplClauseInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is RtClause) return
                val function = element.parent as? RtFunction ?: return
                val impl = function.owner as? RtImplItem ?: return
                if (impl.traitRef == null || element.keyword !in CONTRACT) return
                val keyword = element.node.firstChildNode.psi
                holder.registerProblem(keyword, RattleBundle.message("inspections.an.impl.cant.add.clauses.put.on", element.keyword))
            }
        }
    }

    companion object {
        val CONTRACT: Set<String> = setOf("requires", "ensures")
    }
}

/** Two parameters, fields, variants, type parameters, clauses or items of one name. */
class RattleDuplicateNameInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                when (element) {
                    is RtFunction -> {
                        val parameters = element.valueParameters.flatMap { PsiTreeUtil.findChildrenOfType(it, RtBindingPat::class.java) }
                        report(parameters.filter { it.isDeclaration }, "parameter")
                        for (clauses in element.clauses.groupBy { it.keyword + if (it.isSpatial) "*" else "" }.values) report(clauses, "clause")
                        typeParameters(element)
                    }
                    is RtStructItem -> {
                        report(element.namedFields, "field")
                        typeParameters(element)
                    }
                    is RtEnumItem -> {
                        report(element.variants, "variant")
                        typeParameters(element)
                    }
                    is RtEnumVariant -> report(element.namedFields, "field")
                }
                if (element is RtItemsOwner) items(element)
            }

            private fun typeParameters(owner: PsiElement) {
                val list = owner.node.findChildByType(RtElementTypes.TYPE_PARAMETER_LIST)?.psi ?: return
                val parameters = PsiTreeUtil.getChildrenOfTypeAsList(list, RtNamedElement::class.java)
                for (group in parameters.groupBy { it.node.elementType === RtElementTypes.LIFETIME_PARAMETER }.values) {
                    report(group, "parameter")
                }
            }

            private fun items(owner: RtItemsOwner) {
                val named = owner.items.filterIsInstance<RtNamedElement>().filter { item ->
                    // What is compiled only under a condition may have a twin under another.
                    (item as RtItem).attributes.none { it.attributeName in CONDITIONAL }
                }
                for ((space, items) in named.groupBy { space(it) }) {
                    if (space != null) report(items, "item")
                }
            }

            private fun space(item: RtNamedElement): String? = when (item.node.elementType) {
                RtElementTypes.FUNCTION, RtElementTypes.CONSTANT, RtElementTypes.STATIC_ITEM -> "values"
                RtElementTypes.STRUCT_ITEM, RtElementTypes.ENUM_ITEM, RtElementTypes.TRAIT_ITEM, RtElementTypes.TYPE_ALIAS,
                RtElementTypes.MOD_ITEM, RtElementTypes.MOD_DECL,
                -> "types"
                else -> null
            }

            private fun report(elements: List<RtNamedElement>, what: String) {
                val seen = HashSet<String>()
                for (element in elements) {
                    val name = element.name?.takeIf { it != "_" } ?: continue
                    if (seen.add(name)) continue
                    val at = element.nameIdentifier ?: continue
                    holder.registerProblem(at, RattleBundle.message("inspections.a.second.named", what, name), ProblemHighlightType.GENERIC_ERROR)
                }
            }
        }
    }

    private companion object {
        val CONDITIONAL = setOf("cfg", "cfg_attr", "target")
    }
}

/**
 * A character that no file of Rattle may hold, even in a comment: a control, a line break other than the
 * usual one, a mark that has no width or one that turns the direction of the text. Any of them could make
 * a contract look unlike what the compiler reads. The list is that of the compiler's `Characters.antt`.
 */
class RattleForbiddenCharacterInspection : LocalInspectionTool() {
    override fun checkFile(file: PsiFile, manager: InspectionManager, isOnTheFly: Boolean): Array<ProblemDescriptor>? {
        if (file !is RtFile) return null
        val text = file.viewProvider.contents
        var found: ArrayList<ProblemDescriptor>? = null
        for (index in text.indices) {
            val c = text[index]
            // Nearly every character is a plain one.
            if (c.code in 0x20..0x7e || c == '\n' || !isForbidden(c)) continue
            val list = found ?: ArrayList<ProblemDescriptor>().also { found = it }
            val code = "U+%04X".format(c.code)
            list += manager.createProblemDescriptor(
                file, TextRange(index, index + 1), RattleBundle.message("inspections.the.character.may.not.be.in.a", code, name(c)),
                ProblemHighlightType.GENERIC_ERROR, isOnTheFly, RemoveCharactersFix(),
            )
            if (list.size >= 100) break
        }
        return found?.toTypedArray()
    }

    private class RemoveCharactersFix : LocalQuickFix {
        override fun getFamilyName(): String = RattleBundle.message("inspections.remove.the.forbidden.characters.of.the.file")

        override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
            val file = descriptor.psiElement?.containingFile ?: return
            val document = PsiDocumentManager.getInstance(project).getDocument(file) ?: return
            val text = document.charsSequence
            for (index in text.indices.reversed()) {
                // A break of a line stays one.
                if (!isForbidden(text[index])) continue
                document.replaceString(index, index + 1, if (text[index] == '\u2028' || text[index] == '\u2029' || text[index] == '\u0085') "\n" else "")
            }
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
    }

    companion object {
        fun isForbidden(c: Char): Boolean = when (c.code) {
            0x09, 0x0a -> false
            // The editor keeps a line's end as a line feed alone, so a carriage return here is a stray one.
            in 0x00..0x1f, 0x7f -> true
            in 0x80..0x9f -> true
            0x061c -> true
            in 0x200b..0x200f -> true
            in 0x2028..0x202e -> true
            in 0x2066..0x2069 -> true
            else -> false
        }

        fun name(c: Char): String = when (c.code) {
            in 0x00..0x1f, in 0x7f..0x9f -> RattleBundle.message("inspections.a.control")
            0x200b -> RattleBundle.message("inspections.a.space.with.no.width")
            0x200c, 0x200d -> RattleBundle.message("inspections.a.joiner.with.no.width")
            0x2028, 0x2029 -> RattleBundle.message("inspections.a.line.break")
            else -> RattleBundle.message("inspections.a.mark.that.turns.the.texts.direction")
        }
    }
}

/**
 * A call that is a `compile_error!` or turns into one, which the compiler refuses with "this expands to a
 * `compile_error!`". A macro has such a rule for the input that it doesn't take.
 */
class RattleCompileErrorInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (!RtMacroExpansions.isCall(element)) return
                val message = RtMacroExpansions.requestedError(element) ?: return
                // What is compiled only under a condition may be there to refuse the other case.
                val isConditional = generateSequence(element) { it.parent }.takeWhile { it !is PsiFile }
                    .any { item -> item is RtItem && item.attributes.any { it.attributeName in CONDITIONAL } }
                if (isConditional) return
                val at = PsiTreeUtil.getChildOfType(element, RtPath::class.java) ?: element
                holder.registerProblem(at, RattleBundle.message("inspections.this.expands.to.a.compile.error", message), ProblemHighlightType.GENERIC_ERROR)
            }
        }
    }

    private companion object {
        val CONDITIONAL = setOf("cfg", "cfg_attr", "target")
    }
}
