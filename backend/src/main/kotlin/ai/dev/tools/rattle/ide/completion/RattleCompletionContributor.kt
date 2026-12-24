package ai.dev.tools.rattle.ide.completion

import ai.dev.tools.rattle.lang.kindText
import ai.dev.tools.rattle.index.RtCratesIndex
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtBlock
import ai.dev.tools.rattle.psi.RtConstant
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtMacroRules
import ai.dev.tools.rattle.psi.RtMembers
import ai.dev.tools.rattle.psi.RtMeta
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtNamedElementImpl
import ai.dev.tools.rattle.psi.RtNamedField
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtStaticItem
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtUseTree
import ai.dev.tools.rattle.psi.RtValueParameter
import ai.dev.tools.rattle.resolve.RtContainers
import ai.dev.tools.rattle.resolve.RtCrates
import ai.dev.tools.rattle.resolve.RtInference
import ai.dev.tools.rattle.resolve.RtLexicalScope
import ai.dev.tools.rattle.resolve.RtModules
import ai.dev.tools.rattle.resolve.RtNamespace
import ai.dev.tools.rattle.resolve.RtPathResolver
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.resolve.RtUseResolver
import ai.dev.tools.rattle.types.RtLowering
import ai.dev.tools.rattle.types.RtTy
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.EditorModificationUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil

/**
 * What can be written at the caret: the names in scope, the members of what a path or a value names, a
 * struct's fields, and the keywords that fit the place.
 */
class RattleCompletionContributor : CompletionContributor() {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        val position = parameters.position
        if (position.containingFile !is RtFile) return
        val type = position.node.elementType
        if (type !== RtTokens.IDENTIFIER) return
        val context = RtResolveContext()
        val parent = position.parent ?: return
        val collector = Collector(result)
        when {
            parent is RtPath -> path(parent, collector, context)
            parent is RtUseTree -> useTree(parent, collector, context)
            parent.node.elementType === RtElementTypes.FIELD_EXPR || parent.node.elementType === RtElementTypes.METHOD_CALL_EXPR ->
                members(parent, collector, context)
            parent.node.elementType === RtElementTypes.STRUCT_LITERAL_FIELD -> {
                literalFields(parent, collector, context)
                if (parent.node.findChildByType(RtTokens.COLON) == null) scope(parent, RtNamespace.VALUES_ONLY, collector, context, call = false)
            }
            parent is RtBindingPat -> pattern(parent, collector, context)
            parent is PsiErrorElement -> itemKeywords(parent, collector)
        }
    }

    private class Collector(private val result: CompletionResultSet) {
        private val seen = HashSet<String>()

        fun add(name: String, element: PsiElement, call: Boolean = true, priority: Double = 0.0) {
            if (!seen.add(name)) return
            result.addElement(PrioritizedLookupElement.withPriority(lookup(name, element, call), priority))
        }

        fun keyword(word: String, tail: String = " ") {
            if (!seen.add(word)) return
            val element = LookupElementBuilder.create(word).bold().withInsertHandler { context, _ ->
                if (tail.isNotEmpty()) EditorModificationUtil.insertStringAtCaret(context.editor, tail)
            }
            result.addElement(PrioritizedLookupElement.withPriority(element, -10.0))
        }

        fun element(name: String, element: LookupElement, priority: Double) {
            if (!seen.add(name)) return
            result.addElement(PrioritizedLookupElement.withPriority(element, priority))
        }

        fun plain(word: String, typeText: String? = null, priority: Double = -5.0) {
            if (!seen.add(word)) return
            result.addElement(PrioritizedLookupElement.withPriority(LookupElementBuilder.create(word).withTypeText(typeText), priority))
        }
    }

    // Paths

    private fun path(path: RtPath, collector: Collector, context: RtResolveContext) {
        val holder = path.parent?.node?.elementType
        if (holder === RtElementTypes.META) {
            ATTRIBUTES.forEach { collector.plain(it, "attribute", 0.0) }
            return
        }
        val isMacro = holder === RtElementTypes.MACRO_EXPR || holder === RtElementTypes.MACRO_CALL
        val isType = holder === RtElementTypes.PATH_TYPE || holder === RtElementTypes.TRAIT_REF
        val isValue = holder === RtElementTypes.PATH_EXPR
        val qualifier = path.qualifier
        if (qualifier != null) {
            // After `a::`, whatever `a` holds may follow, since the path may go on.
            for (container in RtPathResolver.resolve(qualifier, context)) {
                for ((name, elements) in RtContainers.allMembers(container, context)) {
                    val element = elements.firstOrNull { !isType || RtNamespace.TYPES in RtNamespace.of(it) } ?: continue
                    collector.add(name, element, call = isValue)
                }
            }
            if (qualifier.qualifier == null && qualifier.referenceNameElement?.node?.elementType in MODULE_WORDS) collector.keyword("super", "::")
            return
        }
        if (path.typeQualifier != null) return
        if (isDeriveArgument(path)) {
            DERIVES.forEach { collector.plain(it, "derive", 0.0) }
            return
        }
        val namespaces = when {
            isMacro -> RtNamespace.MACROS_ONLY
            isType -> RtNamespace.TYPES_ONLY
            else -> RtNamespace.ITEMS
        }
        scope(path, namespaces, collector, context, call = isValue)
        if (isType) PRIMITIVE_TYPES.forEach { collector.plain(it, "primitive") }
        if (!isMacro) {
            collector.keyword("Self", "")
            collector.keyword("crate", "::")
            collector.keyword("super", "::")
        }
        if (isValue) {
            collector.keyword("self", "")
            EXPRESSION_KEYWORDS.forEach { collector.keyword(it) }
            VALUE_WORDS.forEach { collector.keyword(it, "") }
            val statement = path.parent?.parent
            if (statement?.node?.elementType === RtElementTypes.EXPR_STMT && statement.firstChild === path.parent) {
                STATEMENT_KEYWORDS.forEach { collector.keyword(it) }
                ITEM_KEYWORDS.forEach { collector.keyword(it) }
                collector.keyword("prove!", " {  }")
            }
        }
    }

    private fun isDeriveArgument(path: RtPath): Boolean {
        val arguments = PsiTreeUtil.findFirstParent(path) { it.node?.elementType === RtElementTypes.META_ARGS } ?: return false
        return (arguments.parent as? RtMeta)?.metaName == "derive"
    }

    /** The names that the place sees, then those of the prelude, and the crates. */
    private fun scope(place: PsiElement, namespaces: Set<RtNamespace>, collector: Collector, context: RtResolveContext, call: Boolean) {
        // A variant is a type only as the start of `Rect { .. }`, so a type's place doesn't offer it.
        val typesOnly = namespaces === RtNamespace.TYPES_ONLY
        for ((name, elements) in RtLexicalScope.visible(place, namespaces, context)) {
            val element = elements.firstOrNull { !typesOnly || it !is RtEnumVariant } ?: continue
            collector.add(name, element, call, if (element is RtBindingPat) 5.0 else 2.0)
        }
        for (crate in listOf("std", "core")) {
            for (root in RtCrates.crateNamed(place, crate)) {
                for (prelude in RtContainers.members(root, "prelude", RtNamespace.TYPES_ONLY, context, associated = false)) {
                    for ((name, elements) in RtContainers.allMembers(prelude, context, associated = false)) {
                        elements.firstOrNull { RtNamespace.fits(it, namespaces) && (!typesOnly || it !is RtEnumVariant) }
                            ?.let { collector.add(name, it, call, 1.0) }
                    }
                }
            }
        }
        if (RtNamespace.TYPES in namespaces) crates(place, collector)
    }

    private fun crates(place: PsiElement, collector: Collector) {
        val project = place.project
        val names = HashSet<String>()
        com.intellij.util.indexing.FileBasedIndex.getInstance().processAllKeys(RtCratesIndex.NAME, { names += it; true }, project)
        for (name in names.sorted()) {
            if (RtCrates.crateNamed(place, name).isNotEmpty()) collector.plain(name, "crate", 0.5)
        }
    }

    // Imports

    private fun useTree(tree: RtUseTree, collector: Collector, context: RtResolveContext) {
        val qualifier = tree.qualifier
        if (qualifier != null) {
            for (container in RtUseResolver.targets(qualifier, context)) {
                for ((name, elements) in RtContainers.allMembers(container, context, associated = false)) {
                    collector.add(name, elements.first(), call = false)
                }
                if (container is RtFile || container is RtModItem || container is RtModDecl) collector.keyword("self", "")
            }
            return
        }
        val item = PsiTreeUtil.getParentOfType(tree, ai.dev.tools.rattle.psi.RtUseItem::class.java) ?: return
        val module = RtModules.containing(item)?.let { RtModules.items(it) }
        if (module != null) {
            for ((name, elements) in ai.dev.tools.rattle.resolve.RtModuleScope.all(module, context)) collector.add(name, elements.first(), call = false)
        }
        crates(tree, collector)
        collector.keyword("crate", "::")
        collector.keyword("self", "::")
        collector.keyword("super", "::")
    }

    // After a dot

    private fun members(expression: PsiElement, collector: Collector, context: RtResolveContext) {
        val receiver = expression.node.getChildren(RtElementTypes.EXPRESSIONS).firstOrNull()?.psi ?: return
        val type = RtTyping.typeOf(receiver, context)
        if (!type.isKnown) return
        for (field in RtTyping.fields(type, expression, context)) {
            val declared = field.element
            val builder = if (declared != null) LookupElementBuilder.createWithSmartPointer(field.name, declared) else LookupElementBuilder.create(field.name)
            collector.element(field.name, builder.withIcon(AllIcons.Nodes.Field).withTypeText(field.type.render()), 3.0)
        }
        for (member in RtTyping.methods(type, null, expression, context)) {
            val method = member.element as? RtFunction ?: continue
            if (!method.isMethod) continue
            val name = method.name ?: continue
            // The result as it is for this value: `Option<u8>` and not `Option<T>`.
            val result = RtLowering.result(method, context).substitute(member.substitution)
            val text = RtTyping.normalize(result, expression, context).takeIf { it != RtTy.UNIT }?.render()
            collector.element(name, lookup(name, method, call = true, result = text ?: ""), 2.0)
        }
    }

    // Structs

    private fun literalFields(field: PsiElement, collector: Collector, context: RtResolveContext) {
        val body = field.parent ?: return
        val literal = body.parent ?: return
        val path = PsiTreeUtil.getChildOfType(literal, RtPath::class.java) ?: return
        fields(path, body, RtElementTypes.STRUCT_LITERAL_FIELD, field, collector, context, ": ")
    }

    private fun fields(
        path: RtPath,
        body: PsiElement,
        given: com.intellij.psi.tree.IElementType,
        current: PsiElement,
        collector: Collector,
        context: RtResolveContext,
        tail: String,
    ) {
        var target = RtPathResolver.resolve(path, context).firstOrNull()
        if (target is ai.dev.tools.rattle.psi.RtImplItem) target = ai.dev.tools.rattle.resolve.RtTypes.declaration(target.selfType, context)
        val written = body.children.filter { it.node.elementType === given && it !== current }
            .mapNotNull { (if (given === RtElementTypes.FIELD_PAT) RtInference.fieldPatternName(it) else it.node.findChildByType(RtTokens.IDENTIFIER)?.psi)?.text }
            .toSet()
        for (declared in RtInference.namedFields(target, context)) {
            if (declared !is RtNamedField) continue
            val name = declared.name ?: continue
            if (name in written) continue
            collector.addField(name, declared, tail)
        }
    }

    private fun Collector.addField(name: String, field: RtNamedField, tail: String) {
        val element = LookupElementBuilder.createWithSmartPointer(name, field).withIcon(field.icon)
            .withTypeText(field.typeElement?.text?.replace(SPACES, " "))
            .withInsertHandler { context, _ -> if (tail.isNotEmpty()) EditorModificationUtil.insertStringAtCaret(context.editor, tail) }
        // A field comes before a variable of its name, which the scope would add later.
        element(name, element, 10.0)
    }

    // Patterns

    private fun pattern(binding: RtBindingPat, collector: Collector, context: RtResolveContext) {
        val holder = binding.parent ?: return
        if (holder.node.elementType === RtElementTypes.FIELD_PAT) {
            val struct = holder.parent ?: return
            val path = PsiTreeUtil.getChildOfType(struct, RtPath::class.java) ?: return
            fields(path, struct, RtElementTypes.FIELD_PAT, holder, collector, context, "")
            return
        }
        // A lone name of a pattern declares a variable, unless it is a constant, a variant or a type's name.
        if (holder is RtValueParameter) return
        for ((name, elements) in RtLexicalScope.visible(binding, RtNamespace.TYPES_AND_VALUES, context)) {
            val element = elements.firstOrNull {
                it is RtEnumVariant || it is RtConstant || it is RtStaticItem || it is RtStructItem || it is RtEnumItem || it is RtModItem || it is RtModDecl
            } ?: continue
            collector.add(name, element, call = false)
        }
        for (crate in listOf("std", "core")) {
            for (root in RtCrates.crateNamed(binding, crate)) {
                for (prelude in RtContainers.members(root, "prelude", RtNamespace.TYPES_ONLY, context, associated = false)) {
                    for ((name, elements) in RtContainers.allMembers(prelude, context, associated = false)) {
                        elements.firstOrNull { it is RtEnumVariant || it is RtEnumItem || it is RtStructItem }?.let { collector.add(name, it, call = false) }
                    }
                }
            }
        }
        collector.keyword("mut")
        collector.keyword("ref")
    }

    // Items

    /** A word where an item may start, or a clause after a function's signature. */
    private fun itemKeywords(error: PsiErrorElement, collector: Collector) {
        val holder = error.parent
        if (holder !is RtFile && holder !is RtMembers && holder !is RtBlock) return
        ITEM_KEYWORDS.forEach { collector.keyword(it) }
        var before = error.prevSibling
        while (before != null && (before is com.intellij.psi.PsiWhiteSpace || before is com.intellij.psi.PsiComment || before is PsiErrorElement)) {
            before = before.prevSibling
        }
        if (before is RtFunction && before.block == null && before.node.findChildByType(RtTokens.SEMICOLON) == null) {
            CLAUSE_KEYWORDS.forEach { collector.keyword(it, " {  }") }
            collector.keyword("where")
        }
    }

    companion object {
        private val SPACES = Regex("\\s+")

        private val MODULE_WORDS = setOf(RtTokens.SUPER)

        val ITEM_KEYWORDS = listOf(
            "fn", "struct", "enum", "trait", "impl", "mod", "use", "const", "static", "type", "pub", "unsafe", "extern",
            "async", "final", "ghost", "macro_rules!",
        )

        val STATEMENT_KEYWORDS = listOf("let")

        val EXPRESSION_KEYWORDS = listOf(
            "if", "match", "while", "loop", "for", "return", "break", "continue", "unsafe", "do", "move", "async",
        )

        val VALUE_WORDS = listOf("true", "false")

        val CLAUSE_KEYWORDS = listOf("requires", "ensures", "total_if", "panics_only_if", "canceled", "always", "spec")

        val PRIMITIVE_TYPES = listOf(
            "bool", "char", "str", "u8", "u16", "u32", "u64", "u128", "usize", "i8", "i16", "i32", "i64", "i128", "isize",
            "f32", "f64",
        )

        /** The attributes of the language and its contracts. */
        val ATTRIBUTES = listOf(
            "total", "never_panics", "unconfined", "partial", "derive", "test", "inline", "macro_export", "cfg", "allow",
            "targets", "dialect", "path", "repr", "must_use", "doc",
        )

        val DERIVES = listOf("Drop", "Clone", "Copy", "Debug", "Default", "PartialEq", "Eq", "PartialOrd", "Ord", "Hash")

        /** How a name is shown in the list, and what choosing it writes. */
        fun lookup(name: String, element: PsiElement, call: Boolean, result: String? = null): LookupElement {
            var builder = LookupElementBuilder.createWithSmartPointer(name, element)
            if (element is RtNamedElementImpl) builder = builder.withIcon(element.icon)
            when (element) {
                is RtFunction -> {
                    val parameters = element.parameterList?.text?.replace(SPACES, " ") ?: "()"
                    builder = builder.withTailText(parameters, true)
                        .withTypeText(result ?: element.returnType?.text?.removePrefix("->")?.trim()?.replace(SPACES, " "))
                    if (call) builder = builder.withInsertHandler(CallHandler(element.valueParameters.isNotEmpty()))
                }
                is RtMacroRules -> builder = builder.withPresentableText("$name!").withInsertHandler(MacroHandler)
                is RtNamedField -> builder = builder.withTypeText(element.typeElement?.text?.replace(SPACES, " "))
                is RtBindingPat -> {
                    val holder = element.parent
                    val written = holder?.node?.getChildren(RtElementTypes.TYPES)?.firstOrNull()?.text
                    val type = written?.replace(SPACES, " ") ?: RtTyping.typeOfBinding(element).takeIf { it.isKnown }?.render()
                    builder = builder.withTypeText(type).bold()
                }
                is RtConstant, is RtStaticItem ->
                    builder = builder.withTypeText(element.node.getChildren(RtElementTypes.TYPES).firstOrNull()?.text?.replace(SPACES, " "))
                is RtEnumVariant -> builder = builder.withTypeText(element.enum?.name)
                is RtFile -> builder = builder.withIcon(AllIcons.Nodes.Package).withTypeText("crate")
                is RtNamedElement -> builder = builder.withTypeText(element.kindText)
            }
            return builder
        }
    }

    /** Writes the parentheses of a call, unless they are there. */
    private class CallHandler(private val hasParameters: Boolean) : InsertHandler<LookupElement> {
        override fun handleInsert(context: InsertionContext, item: LookupElement) {
            val document = context.document
            val offset = context.tailOffset
            val next = if (offset < document.textLength) document.charsSequence[offset] else ' '
            if (next == '(' || next == ':') return
            document.insertString(offset, "()")
            context.editor.caretModel.moveToOffset(if (hasParameters) offset + 1 else offset + 2)
            if (hasParameters) AutoPopupController.getInstance(context.project).autoPopupParameterInfo(context.editor, null)
        }
    }

    /** Writes the `!` of a macro and its parentheses. */
    private object MacroHandler : InsertHandler<LookupElement> {
        override fun handleInsert(context: InsertionContext, item: LookupElement) {
            val document = context.document
            val offset = context.tailOffset
            val next = if (offset < document.textLength) document.charsSequence[offset] else ' '
            if (next == '!') return
            document.insertString(offset, "!()")
            context.editor.caretModel.moveToOffset(offset + 2)
        }
    }
}
