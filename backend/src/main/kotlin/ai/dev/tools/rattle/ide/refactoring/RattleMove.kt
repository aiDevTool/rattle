package ai.dev.tools.rattle.ide.refactoring

import ai.dev.tools.rattle.lang.RattleFileType
import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtAttribute
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtMacroRules
import ai.dev.tools.rattle.psi.RtMembers
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtNamedField
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtUseItem
import ai.dev.tools.rattle.psi.RtUseTree
import ai.dev.tools.rattle.resolve.RtAnttBridge
import ai.dev.tools.rattle.resolve.RtCrates
import ai.dev.tools.rattle.resolve.RtLexicalScope
import ai.dev.tools.rattle.resolve.RtModules
import ai.dev.tools.rattle.resolve.RtPathResolver
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.resolve.RtTypes
import com.intellij.ide.util.TreeFileChooserFactory
import com.intellij.lang.Language
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiReference
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.move.MoveCallback
import com.intellij.refactoring.move.MoveHandlerDelegate
import com.intellij.refactoring.util.CommonRefactoringUtil

class RattleMoveRefusal(message: String) : Exception(message)

/**
 * Move (F6) for what a file holds at its top: functions, structs, enums, traits, constants, statics and
 * type aliases go to another file of the same crate, and the impls of a struct or an enum go with it.
 */
class RattleMoveItemsHandler : MoveHandlerDelegate() {
    override fun supportsLanguage(language: Language): Boolean = language === RattleLanguage

    override fun canMove(elements: Array<out PsiElement>, targetContainer: PsiElement?, reference: PsiReference?): Boolean =
        elements.isNotEmpty() && elements.all(::isMovable) && (targetContainer == null || targetContainer is RtFile)

    override fun isValidTarget(targetElement: PsiElement?, sources: Array<out PsiElement>): Boolean = targetElement is RtFile

    override fun tryToMove(element: PsiElement, project: Project, dataContext: DataContext?, reference: PsiReference?, editor: Editor?): Boolean {
        // At a name that means an item, it is that item that F6 asks about, and not the one that the name stands in.
        val named = reference?.resolve()?.takeIf { isMovable(it) && it !is RtImplItem } as? RtItem
        val item = named ?: itemAt(element) ?: return false
        move(project, listOf(item), null, editor)
        return true
    }

    override fun doMove(project: Project, elements: Array<out PsiElement>, targetContainer: PsiElement?, callback: MoveCallback?) {
        move(project, elements.filterIsInstance<RtItem>(), targetContainer as? RtFile, null)
        callback?.refactoringCompleted()
    }

    private fun move(project: Project, items: List<RtItem>, given: RtFile?, editor: Editor?) {
        val source = items.firstOrNull()?.containingFile as? RtFile ?: return
        val target = given ?: targetInTests?.invoke(source) ?: if (Refactor.isTest) return else choose(project, source) ?: return
        try {
            RattleItemMover(project, items, target).run()
        } catch (refusal: RattleMoveRefusal) {
            if (editor != null) Refactor.fail(project, editor, TITLE, refusal.message.orEmpty())
            else CommonRefactoringUtil.showErrorMessage(TITLE, refusal.message, null, project)
        }
    }

    private fun choose(project: Project, source: RtFile): RtFile? {
        val root = RtCrates.rootOf(source)
        val chooser = TreeFileChooserFactory.getInstance(project).createFileChooser(
            "Move to a File of the Crate", source, RattleFileType,
        ) { it is RtFile && it != source && RtCrates.rootOf(it) == root }
        chooser.showDialog()
        return chooser.selectedFile as? RtFile
    }

    companion object {
        const val TITLE = "Move"

        /** Where a test moves things to, given where they are. */
        @JvmField var targetInTests: ((RtFile) -> RtFile?)? = null

        fun isMovable(element: PsiElement): Boolean =
            element is RtItem && element.parent is RtFile && element.isPhysical &&
                (element is RtImplItem || (element is RtNamedElement && element !is RtModDecl && element !is RtModItem && element !is RtMacroRules))

        /** The item of the file's top that a place is in the head of: in a body, F6 means what is named there. */
        fun itemAt(element: PsiElement): RtItem? {
            var place: PsiElement? = element
            while (place != null && place !is PsiFile) {
                if (place.node?.elementType === RtElementTypes.BLOCK || place is RtMembers) return null
                if (place is RtItem && place.parent is RtFile) return place.takeIf { isMovable(it) && it !is RtImplItem }
                place = place.parent
            }
            return null
        }
    }
}

/** Works out what moving items to another file of their crate touches, refuses what it can't keep right, and moves them. */
class RattleItemMover(private val project: Project, chosen: List<RtItem>, private val target: RtFile) {
    private val source = chosen.first().containingFile as RtFile
    private val context = RtResolveContext()
    private val manager = source.manager
    private val edits = HashMap<PsiFile, MutableList<Pair<TextRange, String>>>()
    private val imports = LinkedHashMap<PsiElement, LinkedHashSet<String>>()
    private val moved: List<RtItem>
    private lateinit var targetPath: List<String>
    private lateinit var sourcePath: List<String>

    init {
        // A struct's or an enum's impls are no use without it, so they go where it goes.
        val types = chosen.filter { it is RtStructItem || it is RtEnumItem }
        val impls = source.items.filterIsInstance<RtImplItem>().filter { impl ->
            val declared = RtTypes.declaration(impl.selfType, context)
            declared != null && types.any { manager.areElementsEquivalent(it, declared) }
        }
        moved = (chosen + impls).distinct().sortedBy { it.textRange.startOffset }
    }

    private fun refuse(message: String): Nothing = throw RattleMoveRefusal(message)

    private fun edit(place: PsiElement, range: TextRange, text: String) {
        edits.getOrPut(place.containingFile) { ArrayList() } += range to text
    }

    private fun isMoved(element: PsiElement): Boolean = moved.any { PsiTreeUtil.isAncestor(it, element, false) }

    /** A module as the names from its crate down, the crate's name first. */
    private fun segments(module: PsiElement?): List<String>? = when (module) {
        is RtFile -> RtCrates.modulePath(module)?.split("::")
        is RtModItem, is RtModDecl -> RtCrates.modulePath(module)?.split("::")?.plus((module as RtNamedElement).name ?: return null)
        else -> null
    }

    private fun isModuleLevel(element: PsiElement): Boolean {
        val parent = element.parent
        return parent is RtFile || (parent is RtMembers && parent.parent is RtModItem)
    }

    /** The path that names an item or a module from anywhere, if it has one. */
    private fun absolute(element: PsiElement): List<String>? = when {
        element is RtFile || element is RtModDecl || element is RtModItem -> segments(element)
        element is RtEnumVariant -> element.enum?.let(::absolute)?.plus(element.name ?: return null)
        element is RtNamedElement && element is RtItem && isModuleLevel(element) ->
            segments(RtModules.containing(element))?.plus(element.name ?: return null)
        else -> null
    }

    /** A path as it is written in a file: its own crate is `crate`. */
    private fun written(path: List<String>, place: PsiElement): String {
        val own = (place.containingFile as? RtFile)?.let { RtCrates.crateName(it) }
        return (if (path.first() == own) listOf("crate") + path.drop(1) else path).joinToString("::")
    }

    private fun isWithin(module: PsiElement?, root: List<String>): Boolean = segments(module)?.let { it.size >= root.size && it.subList(0, root.size) == root } == true

    fun run() {
        if (target == source) refuse("They are in ${target.name} already")
        if (moved.any { !RattleMoveItemsHandler.isMovable(it) }) refuse("Only what a file holds at its top can be moved")
        sourcePath = segments(source) ?: refuse("${source.name} is in no crate")
        targetPath = segments(target) ?: refuse("${target.name} is in no crate")
        if (RtCrates.rootOf(source) != RtCrates.rootOf(target) || sourcePath.first() != targetPath.first()) {
            refuse("${target.name} is in another crate")
        }
        val named = moved.filterIsInstance<RtNamedElement>()
        for (item in named) {
            val twin = target.items.firstOrNull { it is RtNamedElement && it.name == item.name && it.node.elementType === item.node.elementType }
            if (twin != null) refuse("${target.name} already has a ${item.kind} '${item.name}'")
        }
        checkProofs(named)
        for (item in moved) fromInside(item)
        val public = HashSet<RtItem>()
        for (item in named) if (fromOutside(item)) public += item as RtItem
        regroup()
        for (item in moved) checkMembers(item)
        for (item in public) {
            if (item.isPublic) continue
            val first = item.node.getChildren(null).first {
                it.psi !is RtAttribute && it.elementType !== RtTokens.WHITE_SPACE && it.elementType !in RtTokens.COMMENTS
            }
            edit(item, TextRange.from(first.startOffset, 0), "pub(crate) ")
        }
        apply()
    }

    /** A function's proofs are found by a name that starts with its modules, and a move would lose them. */
    private fun checkProofs(named: List<RtNamedElement>) {
        val folder = RtAnttBridge.crateFolder(source) ?: return
        val texts = listOf(RtAnttBridge.SPECS, RtAnttBridge.PROOFS).mapNotNull(folder::findChild).flatMap { area ->
            val found = ArrayList<VirtualFile>()
            VfsUtilCore.iterateChildrenRecursively(area, null) { if (!it.isDirectory && it.name.endsWith(".antt")) found += it; true }
            found
        }.map { it to VfsUtilCore.loadText(it) }
        if (texts.isEmpty()) return
        for (item in named) {
            val prefix = (sourcePath.drop(1) + item.name.orEmpty()).joinToString("-")
            val pattern = Regex("(?<![\\w-])" + Regex.escape(prefix) + if (item is RtFunction) "-" else "(?![\\w])")
            val (file, _) = texts.firstOrNull { pattern.containsMatchIn(it.second) } ?: continue
            refuse("${file.parent.name}/${file.name} names '$prefix', which the build calls so after the module of '${item.name}'")
        }
    }

    /** What the moved code names: it has to mean the same where it goes. */
    private fun fromInside(item: RtItem) {
        val place: PsiElement = target.items.lastOrNull() ?: target
        val localMacros = source.items.filterIsInstance<RtMacroRules>().mapNotNull { it.name }.toSet()
        for (path in PsiTreeUtil.findChildrenOfType(item, RtPath::class.java)) {
            if (path.qualifier != null || path.typeQualifier != null || path.isAbsolute || Refactor.inMacroText(path)) continue
            val holder = path.parent?.node?.elementType
            if (holder === RtElementTypes.MACRO_EXPR || holder === RtElementTypes.MACRO_CALL) {
                if (path.referenceName in localMacros) refuse("'${(item as? RtNamedElement)?.name ?: "impl"}' calls the macro '${path.referenceName}!' of ${source.name}")
                continue
            }
            if (path.node.findChildByType(RtTokens.CRATE) != null || path.node.findChildByType(RtTokens.SELF_TYPE) != null) continue
            val isSelf = path.node.findChildByType(RtTokens.SELF_VALUE) != null
            if (isSelf && path.parent !is RtPath) continue
            if (isSelf || path.node.findChildByType(RtTokens.SUPER) != null) {
                // `self::a` and `super::a` start from the module that is left: the longest part that names a module is written out.
                var top: RtPath = path
                var module = path.reference?.resolve() ?: continue
                while (true) {
                    val next = top.parent as? RtPath ?: break
                    val meant = next.reference?.resolve()
                    if (meant !is RtFile && meant !is RtModItem && meant !is RtModDecl) break
                    top = next
                    module = meant
                }
                val whole = absolute(module) ?: continue
                edit(path, top.textRange, written(whole, target))
                continue
            }
            val name = path.referenceName ?: continue
            val meant = path.reference?.resolve() ?: continue
            if (isMoved(meant)) continue
            val whole = absolute(meant) ?: continue
            val there = RtLexicalScope.resolve(place, name, RtPathResolver.namespaces(path), context)
            if (there.any { manager.areElementsEquivalent(it, meant) }) continue
            if (there.isNotEmpty()) refuse("'$name' means another thing in ${target.name}")
            checkVisible(meant, name)
            val line = imported(name, meant) ?: (written(whole, target) + if (whole.last() != name) " as $name" else "")
            imports.getOrPut(target) { LinkedHashSet() } += "use $line;"
        }
    }

    /** What is private to a module is seen from it and from the modules in it. */
    private fun checkVisible(meant: PsiElement, name: String) {
        val isPrivate = when (meant) {
            is RtEnumVariant, is RtFile -> false
            is RtItem -> !meant.isPublic
            else -> meant.node.findChildByType(RtElementTypes.VISIBILITY) == null
        }
        if (!isPrivate) return
        val home = if (meant is RtNamedField || (meant is RtFunction && !isModuleLevel(meant))) {
            RtModules.containing(PsiTreeUtil.getParentOfType(meant, RtStructItem::class.java, RtEnumItem::class.java, RtImplItem::class.java) ?: meant)
        } else {
            RtModules.containing(meant)
        }
        val root = segments(home) ?: return
        if (targetPath.size >= root.size && targetPath.subList(0, root.size) == root) return
        refuse("What is moved uses '$name', which is private to ${root.joinToString("::")}")
    }

    /** The path by which the file that is left imports a name, if that path can be read from anywhere. */
    private fun imported(name: String, meant: PsiElement): String? {
        for (use in source.items.filterIsInstance<RtUseItem>()) {
            val leaf = use.useTree?.leaves?.firstOrNull { it.isLeaf && it.importedName == name } ?: continue
            if (leaf.reference?.resolve()?.let { manager.areElementsEquivalent(it, meant) } != true) continue
            val names = ArrayList<String>()
            var tree: RtUseTree? = leaf
            var first: RtUseTree = leaf
            while (tree != null) {
                names.add(0, tree.nameElement?.text ?: return null)
                first = tree
                tree = tree.qualifier
            }
            if (names.last() == "self") names.removeAt(names.size - 1)
            val start = first.reference?.resolve()
            val isWhole = names.first() == "crate" || (start is RtFile && RtCrates.rootOf(start) == start && start != RtCrates.rootOf(source))
            if (!isWhole) return null
            return names.joinToString("::") + (leaf.alias?.name?.let { " as $it" } ?: "")
        }
        return null
    }

    /** What names a moved item from elsewhere. Says whether anything outside the new module still does. */
    private fun fromOutside(item: RtNamedElement): Boolean {
        val name = item.name ?: return false
        val path = targetPath + name
        val references = ReferencesSearch.search(item, item.useScope).findAll().filter { it.element.containingFile is RtFile && it.element.isPhysical }
        val importing = references.mapNotNull { it.element as? RtUseTree }.mapNotNullTo(HashSet()) { RtModules.containing(it) }
        var isUsedOutside = false
        for (reference in references) {
            val element = reference.element
            val inside = isMoved(element)
            val module = RtModules.containing(element)
            if (!inside && !isWithin(module, targetPath)) isUsedOutside = true
            when {
                element is RtUseTree -> reimport(element, written(path, element), !inside && module == target)
                element is RtPath && (element.qualifier != null || element.isAbsolute) -> {
                    val end = element.referenceNameElement?.textRange?.endOffset ?: continue
                    edit(element, TextRange(element.textRange.startOffset, end), written(path, element))
                }
                inside || module == target || module == null || module in importing -> {}
                else -> imports.getOrPut(module) { LinkedHashSet() } += "use ${written(path, element)};"
            }
        }
        return isUsedOutside
    }

    /** An import of a moved item: it names the new place, or goes where the item itself now is. */
    private fun reimport(tree: RtUseTree, path: String, remove: Boolean) {
        val item = PsiTreeUtil.getParentOfType(tree, RtUseItem::class.java) ?: return
        val root = item.useTree ?: return
        val nameEnd = tree.nameElement?.textRange?.endOffset ?: return
        if (PsiTreeUtil.findFirstParent(tree) { it.node?.elementType === RtElementTypes.USE_GROUP } == null) {
            if (remove && root.leaves.size == 1) edit(item, lineOf(item.containingFile.text, item.textRange), "")
            else edit(item, TextRange(root.textRange.startOffset, nameEnd), path)
            return
        }
        if (!tree.isLeaf) refuse("The import '${item.text}' in ${item.containingFile.name} has to be untangled first")
        grouped.getOrPut(item) { ArrayList() } += Triple(tree, path + tree.alias?.name?.let { " as $it" }.orEmpty(), remove)
    }

    /** The entries of import groups that name moved items, by their import. */
    private val grouped = LinkedHashMap<RtUseItem, MutableList<Triple<RtUseTree, String, Boolean>>>()

    /** Takes the moved names out of the groups that import them, and imports them on lines of their own. */
    private fun regroup() {
        for ((item, entries) in grouped) {
            val text = item.containingFile.text
            val gone = entries.mapTo(HashSet()) { it.first }
            val visibility = item.node.findChildByType(RtElementTypes.VISIBILITY)?.text?.plus(" ").orEmpty()
            val indent = text.substring(text.lastIndexOf('\n', item.textRange.startOffset - 1) + 1, item.textRange.startOffset).takeWhile { it == ' ' || it == '\t' }
            val lines = entries.filter { !it.third }.map { "${visibility}use ${it.second};" }
            if (item.useTree?.leaves.orEmpty().all { it in gone }) {
                if (lines.isEmpty()) edit(item, lineOf(text, item.textRange), "") else edit(item, item.textRange, lines.joinToString("\n$indent"))
                continue
            }
            for (tree in gone) {
                var entry: PsiElement = tree
                while (entry.parent.node.elementType !== RtElementTypes.USE_GROUP) entry = entry.parent
                var start = entry.textRange.startOffset
                var end = entry.textRange.endOffset
                var after = end
                while (after < text.length && text[after].isWhitespace()) after++
                if (after < text.length && text[after] == ',') {
                    // With the comma after it.
                    end = after + 1
                    while (end < text.length && text[end] == ' ') end++
                } else {
                    // The last of its group: with the comma before it, unless the entry before it takes that one.
                    var before = start
                    while (before > 0 && text[before - 1].isWhitespace()) before--
                    val previous = generateSequence(entry.prevSibling) { it.prevSibling }.firstOrNull { it is RtUseTree } as? RtUseTree
                    val isPreviousGone = previous != null && (PsiTreeUtil.findChildrenOfType(previous, RtUseTree::class.java) + previous).any { it in gone }
                    if (before > 0 && text[before - 1] == ',' && !isPreviousGone) start = before - 1
                }
                edit(item, TextRange(start, end), "")
            }
            if (lines.isNotEmpty()) edit(item, TextRange.from(item.textRange.endOffset, 0), lines.joinToString("") { "\n$indent$it" })
        }
    }

    /** The fields and methods that are private: the code on the other side of the move must not need them. */
    private fun checkMembers(item: RtItem) {
        // What the moved code reads of what stays.
        for (element in SyntaxTraverser.psiTraverser(item)) {
            val type = element.node?.elementType
            if (type !== RtElementTypes.FIELD_EXPR && type !== RtElementTypes.METHOD_CALL_EXPR && type !== RtElementTypes.STRUCT_LITERAL_FIELD) continue
            for (reference in element.references) {
                val meant = reference.resolve() ?: continue
                if (isMoved(meant) || !meant.isPhysical) continue
                val isMember = meant is RtNamedField || (meant is RtFunction && (meant.owner as? RtImplItem)?.traitRef == null && meant.owner is RtImplItem)
                if (isMember) checkVisible(meant, (meant as RtNamedElement).name.orEmpty())
            }
        }
        // What the code that stays reads of what is moved.
        val members = PsiTreeUtil.findChildrenOfType(item, RtNamedField::class.java).filter { PsiTreeUtil.getParentOfType(it, RtEnumVariant::class.java) == null } +
            PsiTreeUtil.findChildrenOfType(item, RtFunction::class.java).filter { (it.owner as? RtImplItem)?.let { impl -> impl.traitRef == null } == true }
        for (member in members) {
            if (member.node.findChildByType(RtElementTypes.VISIBILITY) != null) continue
            val user = ReferencesSearch.search(member, member.useScope).findAll().map { it.element }
                .firstOrNull { it.isPhysical && !isMoved(it) && !isWithin(RtModules.containing(it), targetPath) } ?: continue
            val where = Refactor.functionOf(user)?.name?.let { "'$it'" } ?: user.containingFile.name
            refuse("'${(member as RtNamedElement).name}' is private, and $where would no longer reach it")
        }
    }

    /** A range with all of its lines, and the empty line after them. */
    private fun lineOf(text: String, range: TextRange): TextRange {
        var start = range.startOffset
        var end = range.endOffset
        while (start > 0 && (text[start - 1] == ' ' || text[start - 1] == '\t')) start--
        while (end < text.length && (text[end] == ' ' || text[end] == '\t')) end++
        if (end < text.length && text[end] == '\n') end++
        if ((start == 0 || text[start - 1] == '\n') && end < text.length && text[end] == '\n') end++
        return TextRange(start, end)
    }

    /** An item with the comments that stand right over it. */
    private fun chunk(item: RtItem): TextRange {
        var start = item.textRange.startOffset
        var before = item.prevSibling
        while (before != null) {
            val type = before.node.elementType
            if (type === RtTokens.WHITE_SPACE && before.text.count { it == '\n' } <= 1) {
                val comment = before.prevSibling?.takeIf { it.node.elementType in RtTokens.COMMENTS } ?: break
                // A comment at the end of another item's line is that item's.
                val line = comment.prevSibling
                if (line != null && !(line.node.elementType === RtTokens.WHITE_SPACE && '\n' in line.text)) break
                start = comment.textRange.startOffset
                before = comment.prevSibling
            } else if (type in RtTokens.COMMENTS && before.textRange.endOffset == start) {
                start = before.textRange.startOffset
                before = before.prevSibling
            } else {
                break
            }
        }
        return TextRange(start, item.textRange.endOffset)
    }

    private fun importsAt(module: PsiElement, lines: Collection<String>) {
        val owner: PsiElement = if (module is RtModItem) module.members ?: return else module
        val items = PsiTreeUtil.getChildrenOfTypeAsList(owner, RtItem::class.java).filter { !isMoved(it) || module != source }
        val existing = items.filterIsInstance<RtUseItem>().mapTo(HashSet()) { it.text.filterNot(Char::isWhitespace) }
        val fresh = lines.filter { it.filterNot(Char::isWhitespace) !in existing }
        if (fresh.isEmpty()) return
        val text = module.containingFile.text
        val last = items.filterIsInstance<RtUseItem>().lastOrNull()
        val first = items.firstOrNull { it.node.elementType !== RtElementTypes.INNER_ATTR }
        when {
            last != null -> {
                val indent = text.substring(text.lastIndexOf('\n', last.textRange.startOffset - 1) + 1, last.textRange.startOffset)
                edit(module, TextRange.from(last.textRange.endOffset, 0), fresh.joinToString("") { "\n$indent$it" })
            }
            first != null -> {
                val at = chunk(first).startOffset
                val indent = text.substring(text.lastIndexOf('\n', at - 1) + 1, at)
                edit(module, TextRange.from(at, 0), fresh.joinToString("") { "$it\n$indent" } + "\n$indent")
            }
            module is RtFile && text.isBlank() -> edit(module, TextRange(0, text.length), fresh.joinToString("") { "$it\n" })
            module is RtFile -> edit(module, TextRange.from(0, 0), fresh.joinToString("") { "$it\n" } + "\n")
            else -> edit(module, TextRange.from(owner.textRange.startOffset + 1, 0), fresh.joinToString("") { "\n    $it" })
        }
    }

    private fun apply() {
        val sourceText = source.text
        val chunks = moved.map(::chunk)
        // What is to change inside the moved code changes in its text. The rest of the file loses the code.
        val own = edits[source].orEmpty()
        val (inner, outer) = own.partition { edit -> chunks.any { it.contains(edit.first) } }
        val pieces = chunks.map { chunk ->
            val piece = StringBuilder(sourceText.substring(chunk.startOffset, chunk.endOffset))
            for ((range, text) in inner.filter { chunk.contains(it.first) }.sortedWith(ORDER)) {
                piece.replace(range.startOffset - chunk.startOffset, range.endOffset - chunk.startOffset, text)
            }
            piece.toString()
        }
        val removals = ArrayList<TextRange>()
        for (chunk in chunks) {
            val lines = lineOf(sourceText, chunk)
            // Two that stood together go as one piece.
            val last = removals.lastOrNull()
            if (last != null && lines.startOffset <= last.endOffset) removals[removals.size - 1] = TextRange(last.startOffset, maxOf(last.endOffset, lines.endOffset))
            else removals += lines
        }
        // The last thing of the file leaves no empty line at its end.
        removals.lastOrNull()?.takeIf { sourceText.substring(it.endOffset).isBlank() }?.let { last ->
            var start = last.startOffset
            while (start >= 2 && sourceText[start - 1] == '\n' && sourceText[start - 2] == '\n') start--
            removals[removals.size - 1] = TextRange(start, last.endOffset)
        }
        edits[source] = (outer + removals.map { it to "" }).toMutableList()
        for ((module, lines) in imports) importsAt(module, lines)
        val files = (edits.keys + target).distinct()
        if (!CommonRefactoringUtil.checkReadOnlyStatus(project, files, false)) return
        val documents = PsiDocumentManager.getInstance(project)
        WriteCommandAction.runWriteCommandAction(project, RattleMoveItemsHandler.TITLE, null, {
            for ((file, list) in edits) {
                val document = documents.getDocument(file) ?: continue
                for ((range, text) in list.sortedWith(ORDER)) document.replaceString(range.startOffset, range.endOffset, text)
                documents.commitDocument(document)
            }
            // The moved code comes last, after whatever else the file got.
            val document = documents.getDocument(target) ?: return@runWriteCommandAction
            val there = document.charsSequence
            if (there.isBlank()) document.setText("")
            val gap = when {
                there.isBlank() -> ""
                there.endsWith("\n\n") -> ""
                there.endsWith("\n") -> "\n"
                else -> "\n\n"
            }
            document.insertString(document.textLength, gap + pieces.joinToString("\n\n") + "\n")
            documents.commitDocument(document)
        }, *files.toTypedArray())
    }

    private companion object {
        /** The last first; and of two at one place, the one that takes text away before the one that only adds. */
        val ORDER: Comparator<Pair<TextRange, String>> =
            compareByDescending<Pair<TextRange, String>> { it.first.startOffset }.thenByDescending { it.first.length }
    }
}
