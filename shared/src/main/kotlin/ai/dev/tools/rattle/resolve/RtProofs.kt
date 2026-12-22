package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttElementTypes
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttNameRef
import ai.dev.tools.rattle.antt.psi.AnttSignature
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtLabelDecl
import ai.dev.tools.rattle.psi.RtPath
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.search.GlobalSearchScopesCore
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil

/**
 * A function and what its crate's `proofs` say of it. A definition there answers for a function when its
 * type names what the build writes of it: `find : find-given` gives the function its invariants, and
 * `find-miss : needs.find-returns-clause-miss-goal` shows a goal of its.
 */
object RtProofs {
    /** Whether a place is in the `proofs` of a crate. */
    private fun inProofs(place: PsiElement): Boolean {
        val file = place.containingFile?.originalFile?.virtualFile ?: return false
        val proofs = RtCrates.crateFolder(file)?.findChild(RtAnttBridge.PROOFS) ?: return false
        return file.path.startsWith(proofs.path + "/")
    }

    /** The functions that the definition of a name in a crate's `proofs` answers for. */
    fun functions(name: AnttDefinedName): List<RtFunction> {
        val signature = name.parent as? AnttSignature ?: return emptyList()
        if (signature.definedNames.firstOrNull() !== name || !inProofs(name)) return emptyList()
        return CachedValuesManager.getCachedValue(signature) {
            val type = signature.type
            val found = if (type == null) emptyList() else PsiTreeUtil.findChildrenOfType(type, AnttNameRef::class.java)
                // A name of the build's has the function's among its dashed parts, or is the function's alone.
                .flatMap { ref -> (ref.reference as PsiPolyVariantReference).multiResolve(false).mapNotNull { it.element as? RtFunction } }
                .distinct()
            CachedValueProvider.Result.create(found, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    /** The definitions of the crate's `proofs` that answer for a function, in the order of their files. */
    fun of(function: RtFunction): List<AnttDefinedName> = CachedValuesManager.getCachedValue(function) {
        CachedValueProvider.Result.create(find(function), PsiModificationTracker.MODIFICATION_COUNT)
    }

    private fun find(function: RtFunction): List<AnttDefinedName> {
        val name = function.name ?: return emptyList()
        val proofs = RtAnttBridge.crateFolder(function)?.findChild(RtAnttBridge.PROOFS) ?: return emptyList()
        val project = function.project
        val files = ArrayList<AnttFile>()
        PsiSearchHelper.getInstance(project).processAllFilesWithWord(name, GlobalSearchScopesCore.directoryScope(project, proofs, true), { file ->
            if (file is AnttFile) files += file
            true
        }, true)
        val found = ArrayList<AnttDefinedName>()
        for (file in files.sortedBy { it.virtualFile?.path.orEmpty() }) {
            for (signature in PsiTreeUtil.findChildrenOfType(file, AnttSignature::class.java)) {
                if (signature.type?.text?.contains(name) != true) continue
                val defined = signature.definedNames.firstOrNull() ?: continue
                if (functions(defined).any { it.isEquivalentTo(function) }) found += defined
            }
        }
        return found
    }

    // Loops and their invariants

    private val LOOPS = TokenSet.create(RtElementTypes.FOR_EXPR, RtElementTypes.WHILE_EXPR, RtElementTypes.LOOP_EXPR)
    internal const val LOOP = "loop-"

    fun isLoop(element: PsiElement): Boolean = element.node?.elementType in LOOPS

    private fun label(loop: PsiElement): RtLabelDecl? = PsiTreeUtil.getChildOfType(loop, RtLabelDecl::class.java)

    /** What stands between a loop's keyword and its body: the pattern of a `for`, the condition of a `while`. */
    private fun <T : PsiElement> inHead(loop: PsiElement, type: Class<T>): List<T> {
        val body = loop.node.getChildren(null).lastOrNull { it.elementType === RtElementTypes.BLOCK } ?: return emptyList()
        return PsiTreeUtil.findChildrenOfType(loop, type).filter { it.textRange.endOffset <= body.startOffset }
    }

    /**
     * What names a loop: its label, the variable of a `for`, or the first variable in the condition of a
     * `while`. The loop itself stands for a variable that is declared elsewhere.
     */
    private fun named(loop: PsiElement): Pair<String, PsiElement>? {
        label(loop)?.let { label -> return label.name?.removePrefix("'")?.let { it to label } }
        return when (loop.node.elementType) {
            RtElementTypes.FOR_EXPR -> {
                val before = loop.node.findChildByType(RtTokens.IN)?.startOffset ?: return null
                val binding = inHead(loop, RtBindingPat::class.java).firstOrNull { it.textRange.endOffset <= before }
                binding?.name?.let { it to binding }
            }
            RtElementTypes.WHILE_EXPR -> inHead(loop, RtPath::class.java).firstOrNull { path ->
                path.qualifier == null && path.parent !is RtPath && path.reference?.resolve() is RtBindingPat
            }?.referenceName?.let { it to loop }
            else -> null
        }
    }

    /** The name that the build gives a loop, as in the field `loop-NAME` of what its function is given. */
    fun loopName(loop: PsiElement): String? = named(loop)?.first

    /** The loops of a function's own body by their names, each with what names it. */
    internal fun loops(function: RtFunction): List<Triple<String, PsiElement, PsiElement>> = CachedValuesManager.getCachedValue(function) {
        val found = ArrayList<Triple<String, PsiElement, PsiElement>>()
        PsiTreeUtil.processElements(function) { element ->
            if (isLoop(element) && PsiTreeUtil.getParentOfType(element, RtFunction::class.java) === function) {
                named(element)?.let { found += Triple(it.first, element, it.second) }
            }
            true
        }
        CachedValueProvider.Result.create(found, PsiModificationTracker.MODIFICATION_COUNT)
    }

    /** The files of the proofs that may name a loop by a variable or a label of the code: none if it names no loop. */
    fun filesNaming(element: PsiElement): List<PsiFile> {
        val loop = PsiTreeUtil.findFirstParent(element, true) { isLoop(it) } ?: return emptyList()
        if (named(loop)?.second !== element) return emptyList()
        val function = PsiTreeUtil.getParentOfType(loop, RtFunction::class.java) ?: return emptyList()
        return of(function).map { it.containingFile }.distinct()
    }

    /** The definition that a name's clause belongs to: `find` for a name in `find = record { .. }`. */
    internal fun definitionAround(ref: AnttNameRef): AnttDefinedName? {
        var clause: PsiElement? = null
        var parent = ref.parent
        while (parent != null && parent !is PsiFile) {
            if (parent.node.elementType === AnttElementTypes.CLAUSE) clause = parent
            parent = parent.parent
        }
        val head = PsiTreeUtil.findChildOfType(clause ?: return null, AnttNameRef::class.java) ?: return null
        if (head === ref) return null
        return (head.reference as PsiPolyVariantReference).multiResolve(false).firstNotNullOfOrNull { it.element as? AnttDefinedName }
    }

    /**
     * What the field `loop-i`, `loop-i-measure` or `loop-i-preserved` of a proof's record is about: the loop named `i` of the
     * function that the record is given for, by its label or its `for` variable where it has one.
     */
    fun loopTargets(ref: AnttNameRef): List<PsiElement> {
        val name = ref.referenceName
        if (!name.startsWith(LOOP) || ref.qualifier != null) return emptyList()
        if (PsiTreeUtil.nextVisibleLeaf(ref)?.text != "=") return emptyList()
        // A loop's name has no dash, so what follows one is the build's: `-measure`, or a goal's `-preserved`.
        val loop = name.removePrefix(LOOP).substringBefore('-')
        val definition = definitionAround(ref) ?: return emptyList()
        return functions(definition).flatMap { loops(it) }.filter { it.first == loop }.map { it.third }
    }

    /** The fields of the proofs' records that give a loop its invariant and its measure. */
    fun invariants(loop: PsiElement): List<AnttNameRef> {
        val function = PsiTreeUtil.getParentOfType(loop, RtFunction::class.java) ?: return emptyList()
        val (name, _, target) = loops(function).firstOrNull { it.second === loop } ?: return emptyList()
        val field = LOOP + name
        return of(function).map { it.containingFile }.distinct().flatMap { file ->
            PsiTreeUtil.findChildrenOfType(file, AnttNameRef::class.java).filter { ref ->
                val written = ref.referenceName
                // A field stands before its `=`; `known.loop-i` only reads the loop's state.
                (written == field || written.startsWith("$field-")) && ref.qualifier == null &&
                    PsiTreeUtil.nextVisibleLeaf(ref)?.text == "=" && (ref.reference as PsiPolyVariantReference).multiResolve(false).any { it.element === target }
            }
        }
    }
}
