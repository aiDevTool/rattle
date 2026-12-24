package ai.dev.tools.rattle.ide.refactoring

import ai.dev.tools.rattle.lang.kindText
import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lang.RattleFileType
import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtAttribute
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtExternCrate
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtGhostUse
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
import ai.dev.tools.rattle.project.RtBuildFile
import ai.dev.tools.rattle.resolve.RtCrates
import ai.dev.tools.rattle.tools.RattleLabels
import ai.dev.tools.rattle.tools.RattleRunTargets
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
import com.intellij.psi.PsiManager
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
 * type aliases go to another file, of the same crate or of another, and the impls of a struct or an enum go with it.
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
        val chooser = TreeFileChooserFactory.getInstance(project).createFileChooser(
            RattleBundle.message("move.move.to.a.file.of.the.crate"), source, RattleFileType,
        ) { it is RtFile && it != source && RtCrates.rootOf(it) != null }
        chooser.showDialog()
        return chooser.selectedFile as? RtFile
    }

    companion object {
        val TITLE: String get() = RattleBundle.message("move.title")

        /** Where a test moves things to, given where they are. */
        @JvmField var targetInTests: ((RtFile) -> RtFile?)? = null

        fun isMovable(element: PsiElement): Boolean =
            element is RtItem && element.parent is RtFile && element.isPhysical &&
                (element is RtImplItem || (element is RtNamedElement && element !is RtModItem))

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

/**
 * Works out what moving items to another file touches, refuses what it can't keep right, and moves them. The
 * file may be of another crate: then what is named across the two has to be `pub`, each crate gets the other
 * among the `deps` of its build file if it now names it, and a move after which two crates would need each
 * other is refused.
 */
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
        if (target == source) refuse(RattleBundle.message("move.they.are.in.already", target.name))
        if (moved.any { !RattleMoveItemsHandler.isMovable(it) }) refuse(RattleBundle.message("move.only.what.a.file.holds.at.its"))
        sourcePath = segments(source) ?: refuse(RattleBundle.message("move.is.in.no.crate", source.name))
        targetPath = segments(target) ?: refuse(RattleBundle.message("move.is.in.no.crate", target.name))
        isAcross = RtCrates.rootOf(source) != RtCrates.rootOf(target) || sourcePath.first() != targetPath.first()
        if (isAcross) {
            // A module's files and a macro's rules name things by the crate that they are in.
            if (moved.any { it is RtModDecl }) refuse(RattleBundle.message("move.a.module.cant.go.to.another.crate", target.name))
            if (moved.any { it is RtMacroRules }) refuse(RattleBundle.message("move.a.macro.cant.go.to.another.crate", target.name))
        }
        val named = moved.filterIsInstance<RtNamedElement>()
        for (item in named) {
            val twin = target.items.firstOrNull { it is RtNamedElement && it.name == item.name && it.node.elementType === item.node.elementType }
            if (twin != null) refuse(RattleBundle.message("move.already.has.a", target.name, item.kindText, item.name))
        }
        for (module in moved.filterIsInstance<RtModDecl>()) fromModule(module)
        // A macro's rules name things where the macro is called, and its calls name it with no module.
        for (macro in moved.filterIsInstance<RtMacroRules>()) checkCalls(macro)
        val plain = named.filter { it !is RtMacroRules }
        checkProofs(plain)
        for (item in moved) if (item !is RtMacroRules) fromInside(item)
        val public = HashSet<RtItem>()
        for (item in plain) if (fromOutside(item)) public += item as RtItem
        regroup()
        for (item in moved) checkMembers(item)
        for (item in public) {
            val visibility = item.node.findChildByType(RtElementTypes.VISIBILITY)
            if (item in abroad) {
                // Another crate sees only what is `pub` with no limit.
                if (visibility != null && visibility.text != "pub") edit(item, visibility.textRange, "pub")
            }
            if (item.isPublic) continue
            val first = item.node.getChildren(null).first {
                it.psi !is RtAttribute && it.elementType !== RtTokens.WHITE_SPACE && it.elementType !in RtTokens.COMMENTS
            }
            edit(item, TextRange.from(first.startOffset, 0), if (item in abroad) "pub " else "pub(crate) ")
        }
        if (isAcross) depend()
        apply()
    }

    // Another crate

    private var isAcross = false

    /** The moved items that a crate other than the new one names. */
    private val abroad = HashSet<RtItem>()

    /** Which crate has to have which among its `deps`: the folder of the one, and the name of the other. */
    private val needed = LinkedHashSet<Pair<VirtualFile, String>>()

    /** The crates that need something, by their folders. */
    private val users = HashMap<VirtualFile, String>()

    private fun crateOf(element: PsiElement): Pair<VirtualFile, String>? {
        val file = element.containingFile?.originalFile as? RtFile ?: return null
        val folder = file.virtualFile?.let(RtCrates::crateFolder) ?: return null
        return folder to (RtCrates.crateName(file) ?: return null)
    }

    /** The code at [user] names [meant]: its crate has to depend on the crate of that. */
    private fun needs(user: PsiElement, meant: PsiElement) {
        val (folder, name) = crateOf(user) ?: return
        val (_, other) = crateOf(meant) ?: return
        users[folder] = name
        if (other != name) needed += folder to other
    }

    private fun crateRule(folder: VirtualFile, name: String): RtBuildFile.Rule? {
        val rules = RattleRunTargets.rules(folder).filter { it.kind == "rattle_library" || it.kind == "rattle_binary" }
        return rules.firstOrNull { it.name == name } ?: rules.firstOrNull { it.crateName == name } ?: rules.singleOrNull()
    }

    /** The crates that a crate names in its `deps`, by their names. */
    private fun depsOf(folder: VirtualFile, name: String): List<String> =
        crateRule(folder, name)?.deps.orEmpty().mapNotNull { RtBuildFile.label(it)?.crateName }

    /**
     * Writes into the build files what the move makes each crate need, and refuses a move after which
     * two crates would need each other.
     */
    private fun depend() {
        val targetFolder = crateOf(target)?.first ?: refuse(RattleBundle.message("move.is.in.no.crate", target.name))
        val sourceFolder = crateOf(source)?.first ?: refuse(RattleBundle.message("move.is.in.no.crate", source.name))
        val folders = HashMap<String, VirtualFile>()
        folders[targetPath.first()] = targetFolder
        folders[sourcePath.first()] = sourceFolder
        for ((folder, name) in users) folders[name] = folder
        fun folderOf(name: String): VirtualFile? = folders[name] ?: RtCrates.foldersNamed(project, name).singleOrNull()?.also { folders[name] = it }
        val names = folders.entries.associate { it.value to it.key }
        val fresh = needed.mapNotNull { (folder, other) -> (names[folder] ?: return@mapNotNull null) to other }
            .filter { (name, other) -> other !in depsOf(folderOf(name) ?: return@filter false, name) }.distinct()

        // With the new ones, no crate may reach itself.
        fun reaches(from: String, to: String, seen: MutableSet<String>): Boolean {
            if (from == to) return true
            if (!seen.add(from)) return false
            val next = folderOf(from)?.let { depsOf(it, from) }.orEmpty() + fresh.filter { it.first == from }.map { it.second }
            return next.any { reaches(it, to, seen) }
        }
        for ((name, other) in fresh) {
            if (reaches(other, name, HashSet())) refuse(RattleBundle.message("move.the.crates.would.need.each.other", name, other))
        }
        val written = LinkedHashMap<PsiFile, String>()
        for ((name, other) in fresh) {
            val folder = folderOf(name) ?: continue
            // The label by which the crate that is left names it, if it does; or the one of its place.
            val known = (crateRule(sourceFolder, sourcePath.first())?.deps.orEmpty() + crateRule(targetFolder, targetPath.first())?.deps.orEmpty())
                .firstOrNull { RtBuildFile.label(it)?.crateName == other && (it.startsWith("//") || it.startsWith("@")) }
            val otherFolder = folderOf(other)
            val label = known ?: otherFolder?.let { place -> crateRule(place, other)?.let { RattleLabels.of(place, it.name) } }
                ?: refuse(RattleBundle.message("move.has.no.label.for", name, other))
            if (known == null && RattleLabels.workspaceOf(folder) != RattleLabels.workspaceOf(otherFolder)) {
                refuse(RattleBundle.message("move.has.no.label.for", name, other))
            }
            val build = RtBuildFile.FILE_NAMES.firstNotNullOfOrNull { folder.findChild(it) }?.let { PsiManager.getInstance(project).findFile(it) }
                ?: refuse(RattleBundle.message("move.has.no.label.for", name, other))
            val rule = crateRule(folder, name) ?: refuse(RattleBundle.message("move.has.no.label.for", name, other))
            // One after another, since each changes the text that the next is written into.
            val text = written[build] ?: build.text
            val (at, added) = RtBuildFile.withDep(text, rule.name, label)
                ?: refuse(RattleBundle.message("move.cant.write.the.deps.of", name, build.virtualFile.path))
            written[build] = text.substring(0, at) + added + text.substring(at)
        }
        for ((build, text) in written) edits.getOrPut(build) { ArrayList() } += TextRange(0, build.textLength) to text
    }

    /** The files of the modules that go, each with how far below the moved module it is, and where they go. */
    private val relocated = LinkedHashMap<RtFile, Int>()
    private val carried = ArrayList<Pair<VirtualFile, VirtualFile?>>()

    private fun below(file: RtFile, depth: Int) {
        if (relocated.put(file, depth) != null) return
        for (inner in PsiTreeUtil.findChildrenOfType(file, RtModDecl::class.java)) {
            val modules = generateSequence(inner.parent) { it.parent }.count { it is RtModItem }
            RtCrates.fileOf(inner)?.let { below(it, depth + 1 + modules) }
        }
    }

    /**
     * A module in a file of its own: its `mod` line goes like any item, and its file goes under the new
     * module. What its code names by `super` is named in full, since that meant the module that is left.
     */
    private fun fromModule(module: RtModDecl) {
        val name = module.name ?: refuse(RattleBundle.message("move.the.module.has.no.name"))
        if (module.attributes.any { it.attributeName == "path" }) refuse(RattleBundle.message("move.path.names.the.file.of.which.would", name))
        val file = RtCrates.fileOf(module) ?: refuse(RattleBundle.message("move.the.module.has.no.file", name))
        val first = relocated.size
        below(file, 0)
        if (target in relocated) refuse(RattleBundle.message("move.is.in.the.module.itself", target.name, name))

        // Where the files of a module's own modules are: beside a root or a `mod.rt`, and else in a folder of its name.
        val targetFile = target.virtualFile ?: refuse(RattleBundle.message("move.is.not.on.disk", target.name))
        val isAtTop = RtCrates.rootOf(target) == target || target.name == "mod.rt"
        val folder = if (isAtTop) targetFile.parent else targetFile.parent.findChild(targetFile.nameWithoutExtension)
        val own = file.virtualFile ?: refuse(RattleBundle.message("move.is.not.on.disk", file.name))
        val pieces = if (own.name == "mod.rt") listOf(own.parent) else listOfNotNull(own, own.parent.findChild(own.nameWithoutExtension)?.takeIf { it.isDirectory })
        for (piece in pieces) {
            if (folder?.findChild(piece.name) != null) refuse(RattleBundle.message("move.already.has", folder.path.substringAfterLast("/src/"), piece.name))
            carried += piece to folder
        }

        for ((moving, depth) in relocated.entries.drop(first)) {
            if (PsiTreeUtil.findChildOfType(moving, com.intellij.psi.PsiErrorElement::class.java) != null) refuse(RattleBundle.message("move.has.a.syntax.error", moving.name))
            for (visibility in SyntaxTraverser.psiTraverser(moving).filter { it.node.elementType === RtElementTypes.VISIBILITY }) {
                val text = visibility.text
                if ("in " in text || ("super" in text && depth == 0)) refuse(RattleBundle.message("move.in.names.a.module.by.where.is", text, moving.name, name))
            }
            for (path in PsiTreeUtil.findChildrenOfType(moving, RtPath::class.java)) {
                if (Refactor.inMacroText(path)) continue
                if (path.qualifier == null && path.typeQualifier == null && path.node.findChildByType(RtTokens.SUPER) != null) {
                    val inline = generateSequence(path.parent) { it.parent }.count { it is RtModItem }
                    var top: RtPath = path
                    var supers = 1
                    while (true) {
                        val next = top.parent as? RtPath ?: break
                        if (next.node.findChildByType(RtTokens.SUPER) == null || next.qualifier !== top) break
                        top = next
                        supers++
                    }
                    outOf(moving, supers - inline, depth, top.textRange, (top.parent as? RtPath)?.referenceName, name)
                    continue
                }
                if (path.parent is RtPath) continue
                val meant = path.reference?.resolve() ?: continue
                seenFrom(meant, path.referenceName ?: continue, name)
            }
            for (use in PsiTreeUtil.findChildrenOfType(moving, RtUseItem::class.java)) {
                val root = use.useTree ?: continue
                for (leaf in root.leaves) leaf.reference?.resolve()?.let { seenFrom(it, leaf.referenceName ?: "", name) }
                if (root.nameElement?.node?.elementType !== RtTokens.SUPER) continue
                val inline = generateSequence(use.parent) { it.parent }.count { it is RtModItem }
                var last: RtUseTree = root
                var supers = 1
                while (true) {
                    val next = last.child?.takeIf { it.nameElement?.node?.elementType === RtTokens.SUPER } ?: break
                    last = next
                    supers++
                }
                val end = last.nameElement?.textRange?.endOffset ?: continue
                outOf(moving, supers - inline, depth, TextRange(root.textRange.startOffset, end), last.child?.referenceName, name)
            }
        }
    }

    /** `super`s that lead out of the moved module name a module that stays: that one is written in full. */
    private fun outOf(file: RtFile, supers: Int, depth: Int, range: TextRange, next: String?, moving: String) {
        if (supers <= depth) return
        // `super::name`, from the module `name` itself, is still its own module where it goes.
        if (supers == depth + 1 && next == moving) return
        var module: PsiElement? = source
        repeat(supers - depth - 1) { module = module?.let(RtModules::parent) }
        val whole = module?.let(::segments) ?: refuse(RattleBundle.message("move.in.names.no.module", file.text.substring(range.startOffset, range.endOffset), file.name))
        edit(file, range, written(whole, file))
    }

    /** What the moved module names outside itself has to be seen from where it goes. */
    private fun seenFrom(meant: PsiElement, name: String, module: String) {
        val home = meant.containingFile as? RtFile ?: return
        if (home in relocated || !meant.isPhysical) return
        if (meant is RtMacroRules) {
            if (!meant.hasAttribute("macro_export")) refuse(RattleBundle.message("move.the.module.calls.the.macro.of.which", module, name, home.name))
            return
        }
        if (meant is RtItem && isModuleLevel(meant) || meant is RtNamedField || meant is RtFunction) checkVisible(meant, name)
    }

    /**
     * A macro with `#[macro_export]` is a name of its crate's root wherever it is written. Any other macro is
     * seen only below where it is written, so its calls have to go with it or be in the file that it goes to.
     */
    private fun checkCalls(macro: RtMacroRules) {
        if (macro.hasAttribute("macro_export")) return
        for (reference in ReferencesSearch.search(macro, macro.useScope).findAll()) {
            val element = reference.element
            if (!element.isPhysical || isMoved(element)) continue
            val file = element.containingFile
            if (file != target) {
                refuse(RattleBundle.message("move.calls.and.would.not.see.it.in", file.name, macro.name, target.name))
            }
        }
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
            refuse(RattleBundle.message("move.names.which.the.build.calls.so.after", file.parent.name, file.name, prefix, item.name))
        }
    }

    /** What the moved code names: it has to mean the same where it goes. */
    private fun fromInside(item: RtItem) {
        val place: PsiElement = target.items.lastOrNull() ?: target
        // A macro that goes along, or that its crate exports, is seen where the code goes.
        val localMacros = source.items.filterIsInstance<RtMacroRules>()
            .filter { it !in moved && !it.hasAttribute("macro_export") }.mapNotNull { it.name }.toSet()
        for (path in PsiTreeUtil.findChildrenOfType(item, RtPath::class.java)) {
            if (path.qualifier != null || path.typeQualifier != null || path.isAbsolute || Refactor.inMacroText(path)) continue
            val holder = path.parent?.node?.elementType
            if (holder === RtElementTypes.MACRO_EXPR || holder === RtElementTypes.MACRO_CALL) {
                if (path.referenceName in localMacros) refuse(RattleBundle.message("move.calls.the.macro.of", (item as? RtNamedElement)?.name ?: "impl", path.referenceName, source.name))
                continue
            }
            val crateWord = path.node.findChildByType(RtTokens.CRATE)
            if (crateWord != null && isAcross && path.parent?.node?.elementType !== RtElementTypes.VISIBILITY) {
                // `crate` meant the crate that is left.
                val meant = (generateSequence(path) { it.parent as? RtPath }.last()).reference?.resolve()
                if (meant != null && !isMoved(meant)) {
                    abroadCheck(meant, path.text)
                    needs(target, source)
                    edit(path, crateWord.textRange, sourcePath.first())
                }
                continue
            }
            if (crateWord != null || path.node.findChildByType(RtTokens.SELF_TYPE) != null) continue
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
            if (isAcross && meant.isPhysical) {
                // Only a crate that the old one names in its `deps` is one to name here: the rest comes with the language.
                val other = crateOf(meant)?.second
                val isNamed = other == sourcePath.first() || other in depsOf(crateOf(source)!!.first, sourcePath.first())
                if (other != null && isNamed) {
                    needs(target, meant)
                    if (other == sourcePath.first()) abroadCheck(meant, name)
                }
            }
            val whole = absolute(meant) ?: continue
            val there = RtLexicalScope.resolve(place, name, RtPathResolver.namespaces(path), context)
            if (there.any { manager.areElementsEquivalent(it, meant) }) continue
            if (there.isNotEmpty()) refuse(RattleBundle.message("move.means.another.thing.in", name, target.name))
            checkVisible(meant, name)
            val line = imported(name, meant) ?: (written(whole, target) + if (whole.last() != name) " as $name" else "")
            imports.getOrPut(target) { LinkedHashSet() } += "use $line;"
        }
    }

    /** What stays in the old crate and is named from the new one has to be `pub` with no limit. */
    private fun abroadCheck(meant: PsiElement, name: String) {
        if (meant is RtFile || meant is RtEnumVariant) return
        val visibility = meant.node.findChildByType(RtElementTypes.VISIBILITY)?.text
        if (visibility != "pub") refuse(RattleBundle.message("move.what.is.moved.uses.which.another.crate", name, sourcePath.first()))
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
        refuse(RattleBundle.message("move.what.is.moved.uses.which.is.private", name, root.joinToString("::")))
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
            if (isAcross && !inside && crateOf(element)?.second != targetPath.first()) {
                abroad += item as RtItem
                needs(element, target)
            }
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
        if (!tree.isLeaf) refuse(RattleBundle.message("move.the.import.in.has.to.be.untangled", item.text, item.containingFile.name))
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
            val visibility = member.node.findChildByType(RtElementTypes.VISIBILITY)?.text
            if (isAcross && visibility != null && visibility != "pub") {
                val user = ReferencesSearch.search(member, member.useScope).findAll().map { it.element }
                    .firstOrNull { it.isPhysical && !isMoved(it) && crateOf(it)?.second != targetPath.first() }
                if (user != null) {
                    val where = Refactor.functionOf(user)?.name?.let { "'$it'" } ?: user.containingFile.name
                    refuse(RattleBundle.message("move.is.private.and.would.no.longer.reach", (member as RtNamedElement).name, where))
                }
            }
            if (visibility != null) continue
            val user = ReferencesSearch.search(member, member.useScope).findAll().map { it.element }
                .firstOrNull { it.isPhysical && !isMoved(it) && !isWithin(RtModules.containing(it), targetPath) } ?: continue
            val where = Refactor.functionOf(user)?.name?.let { "'$it'" } ?: user.containingFile.name
            refuse(RattleBundle.message("move.is.private.and.would.no.longer.reach", (member as RtNamedElement).name, where))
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
            if (document.charsSequence.isBlank()) document.setText("")
            // But a macro has to stand above its calls: it goes before the first thing that is no import.
            val first = target.items.firstOrNull { it !is RtUseItem && it !is RtGhostUse && it !is RtModDecl && it !is RtExternCrate }
            val macros = pieces.filterIndexed { index, _ -> moved[index] is RtMacroRules }
            val pieces = pieces.filterIndexed { index, _ -> moved[index] !is RtMacroRules }
            if (macros.isNotEmpty()) {
                if (first != null) {
                    document.insertString(chunk(first).startOffset, macros.joinToString("") { it + "\n\n" })
                } else {
                    val text = document.charsSequence
                    val gap = if (text.isEmpty() || text.endsWith("\n\n")) "" else if (text.endsWith("\n")) "\n" else "\n\n"
                    document.insertString(document.textLength, gap + macros.joinToString("\n\n") + "\n")
                }
                documents.commitDocument(document)
            }
            // The files of a moved module go under the module that now declares it.
            for ((piece, folder) in carried) {
                val parent = folder ?: target.virtualFile.parent.createChildDirectory(this, target.virtualFile.nameWithoutExtension)
                piece.move(this, parent)
            }
            if (pieces.isEmpty()) return@runWriteCommandAction
            val there = document.charsSequence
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
