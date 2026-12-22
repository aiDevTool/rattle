package ai.dev.tools.rattle.ide.antt

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttElementTypes
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttNamedDecl
import ai.dev.tools.rattle.antt.psi.AnttSignature
import com.intellij.ide.projectView.PresentationData
import com.intellij.ide.structureView.StructureViewBuilder
import com.intellij.ide.structureView.StructureViewModel
import com.intellij.ide.structureView.StructureViewModelBase
import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder
import com.intellij.ide.util.treeView.smartTree.Sorter
import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.lang.PsiStructureViewFactory
import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.editor.Editor
import com.intellij.psi.NavigatablePsiElement
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile

class AnttStructureViewFactory : PsiStructureViewFactory {
    override fun getStructureViewBuilder(psiFile: PsiFile): StructureViewBuilder? {
        if (psiFile !is AnttFile) return null
        return object : TreeBasedStructureViewBuilder() {
            override fun createStructureViewModel(editor: Editor?): StructureViewModel =
                object : StructureViewModelBase(psiFile, editor, AnttStructureElement(psiFile)), StructureViewModel.ElementInfoProvider {
                    init {
                        withSuitableClasses(AnttDefinedName::class.java)
                    }

                    override fun getSorters(): Array<Sorter> = arrayOf(Sorter.ALPHA_SORTER)

                    override fun isAlwaysShowsPlus(element: StructureViewTreeElement): Boolean = false

                    override fun isAlwaysLeaf(element: StructureViewTreeElement): Boolean = false
                }
        }
    }
}

/** A file, or a name that it declares. Under a name stand its constructors, its fields, or the names of its block. */
class AnttStructureElement(private val element: PsiElement) : StructureViewTreeElement {
    override fun getValue(): Any = element

    override fun navigate(requestFocus: Boolean) {
        (element as? NavigatablePsiElement)?.navigate(requestFocus)
    }

    override fun canNavigate(): Boolean = (element as? NavigatablePsiElement)?.canNavigate() == true

    override fun canNavigateToSource(): Boolean = (element as? NavigatablePsiElement)?.canNavigateToSource() == true

    override fun getPresentation(): ItemPresentation = when (element) {
        is AnttDefinedName -> PresentationData(element.text, AnttStructure.typeText(element), element.icon, null)
        is PsiFile -> PresentationData(element.name, null, element.getIcon(0), null)
        else -> PresentationData(element.text, null, null, null)
    }

    override fun getChildren(): Array<TreeElement> = AnttStructure.childrenOf(element).map(::AnttStructureElement).toTypedArray()
}

object AnttStructure {
    private val SPACES = Regex("\\s+")

    /** The type of a signature's name, on one line and cut if it is long. */
    fun typeText(name: AnttDefinedName): String? {
        val type = (name.parent as? AnttSignature)?.type?.text ?: return null
        val line = type.trim().replace(SPACES, " ")
        return if (line.length > 60) line.take(57) + "…" else line
    }

    /** The names that a file or a block declares, in their order. Imports and `mod` lines of other files are left out. */
    private fun declared(container: PsiElement): List<AnttDefinedName> {
        val found = ArrayList<AnttDefinedName>()
        var child = container.firstChild
        while (child != null) {
            when (child.node.elementType) {
                AnttElementTypes.SIGNATURE -> found += (child as AnttSignature).definedNames
                AnttElementTypes.DATA_DECL, AnttElementTypes.RECORD_DECL, AnttElementTypes.RULESET_DECL ->
                    (child as AnttNamedDecl).definedName?.let { found += it }
                AnttElementTypes.MOD_DECL, AnttElementTypes.MODULE_DECL -> {
                    val module = child as AnttNamedDecl
                    val name = module.definedName
                    if (name == null) module.block?.let { found += declared(it) } else if (module.isNamedBlock) found += name
                }
                AnttElementTypes.MUTUAL_DECL -> child.node.findChildByType(AnttElementTypes.BLOCK)?.psi?.let { found += declared(it) }
            }
            child = child.nextSibling
        }
        return found
    }

    fun childrenOf(element: PsiElement): List<PsiElement> = when (element) {
        is AnttFile -> declared(element)
        is AnttDefinedName -> when (val holder = element.parent) {
            is AnttNamedDecl -> holder.block?.let(::declared).orEmpty()
            // The functions of a definition's `where` block, which may hang on its signature or on a clause.
            is AnttSignature -> if (holder.definedNames.firstOrNull() !== element) emptyList() else whereBlocks(holder).flatMap(::declared)
            else -> emptyList()
        }
        else -> emptyList()
    }

    private fun whereBlocks(signature: AnttSignature): List<PsiElement> {
        val names = signature.definedNames.map { it.name }.toSet()
        val blocks = ArrayList<PsiElement>()
        signature.block?.let { blocks += it }
        var next = signature.nextSibling
        while (next != null) {
            val type = next.node.elementType
            if (type === AnttElementTypes.CLAUSE) {
                // A clause belongs to the signature above it while it begins with one of its names.
                val first = next.firstChild?.text
                if (first !in names) break
                next.node.findChildByType(AnttElementTypes.BLOCK)?.psi?.let { blocks += it }
            } else if (type in AnttElementTypes.DECLARATIONS && type !== AnttElementTypes.UNFOLDING_DECL) {
                break
            }
            next = next.nextSibling
        }
        return blocks
    }
}
