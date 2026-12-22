package ai.dev.tools.rattle.ide.structure

import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtExternBlock
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtGhostUse
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtItemsOwner
import ai.dev.tools.rattle.psi.RtMacroCall
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtUseItem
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

class RattleStructureViewFactory : PsiStructureViewFactory {
    override fun getStructureViewBuilder(psiFile: PsiFile): StructureViewBuilder? {
        if (psiFile !is RtFile) return null
        return object : TreeBasedStructureViewBuilder() {
            override fun createStructureViewModel(editor: Editor?): StructureViewModel = RattleStructureViewModel(psiFile, editor)
        }
    }
}

class RattleStructureViewModel(file: RtFile, editor: Editor?) :
    StructureViewModelBase(file, editor, RattleStructureElement(file)),
    StructureViewModel.ElementInfoProvider {
    init {
        withSuitableClasses(RtItem::class.java, RtNamedElement::class.java)
    }

    override fun getSorters(): Array<Sorter> = arrayOf(Sorter.ALPHA_SORTER)

    override fun isAlwaysShowsPlus(element: StructureViewTreeElement): Boolean = false

    override fun isAlwaysLeaf(element: StructureViewTreeElement): Boolean = element.value is RtFunction
}

class RattleStructureElement(private val element: PsiElement) : StructureViewTreeElement {
    override fun getValue(): Any = element

    override fun navigate(requestFocus: Boolean) {
        (element as? NavigatablePsiElement)?.navigate(requestFocus)
    }

    override fun canNavigate(): Boolean = (element as? NavigatablePsiElement)?.canNavigate() == true

    override fun canNavigateToSource(): Boolean = (element as? NavigatablePsiElement)?.canNavigateToSource() == true

    /** A list of symbols says where each one is. In the tree of one file that is plain, so it is left out here. */
    override fun getPresentation(): ItemPresentation {
        val own = (element as? NavigatablePsiElement)?.presentation ?: return PresentationData(element.text, null, null, null)
        return PresentationData(own.presentableText, null, own.getIcon(false), null)
    }

    override fun getChildren(): Array<TreeElement> = childrenOf(element).map(::RattleStructureElement).toTypedArray()

    companion object {
        /** What the structure view shows under an element. Imports and macros' calls are left out. */
        fun childrenOf(element: PsiElement): List<PsiElement> = when (element) {
            is RtItemsOwner -> element.items.filterNot { it is RtUseItem || it is RtGhostUse || it is RtMacroCall }
            is RtModItem -> element.members?.let(::childrenOf).orEmpty()
            is RtTraitItem -> element.members?.let(::childrenOf).orEmpty()
            is RtImplItem -> element.members?.let(::childrenOf).orEmpty()
            is RtExternBlock -> element.members?.let(::childrenOf).orEmpty()
            is RtStructItem -> element.namedFields
            is RtEnumItem -> element.variants
            else -> emptyList()
        }
    }
}
