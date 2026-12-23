package ai.dev.tools.rattle.ide.refactoring

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.psi.RtFunction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.EditableModel
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.event.DocumentEvent
import javax.swing.table.AbstractTableModel

/** Asks what a function is to be called, take and return. */
class RattleChangeSignatureDialog(private val project: Project, private val function: RtFunction, before: RattleSignature) : DialogWrapper(project, true) {
    private class Row(val old: Int, var name: String, var type: String, var default: String)

    private val rows = before.parameters.mapTo(ArrayList()) { Row(it.old, it.name, it.type, "") }
    private val name = JBTextField(before.name)
    private val returned = JBTextField(before.returnType)
    private val preview = JBLabel()

    private val model = object : AbstractTableModel(), EditableModel {
        private val titles = listOf(RattleBundle.message("change.signature.dialog.name"), RattleBundle.message("change.signature.dialog.type"), RattleBundle.message("change.signature.dialog.value.for.the.callers"))

        override fun getRowCount(): Int = rows.size

        override fun getColumnCount(): Int = titles.size

        override fun getColumnName(column: Int): String = titles[column]

        override fun getValueAt(row: Int, column: Int): Any = when (column) {
            0 -> rows[row].name
            1 -> rows[row].type
            else -> rows[row].default
        }

        /** Only a new parameter needs a value: the callers already give one for the others. */
        override fun isCellEditable(row: Int, column: Int): Boolean = column < 2 || rows[row].old < 0

        override fun setValueAt(value: Any?, row: Int, column: Int) {
            val text = value?.toString().orEmpty().trim()
            when (column) {
                0 -> rows[row].name = text
                1 -> rows[row].type = text
                else -> rows[row].default = text
            }
            fireTableCellUpdated(row, column)
            refresh()
        }

        override fun addRow() {
            rows += Row(-1, "", "", "")
            fireTableRowsInserted(rows.size - 1, rows.size - 1)
            refresh()
        }

        override fun removeRow(index: Int) {
            rows.removeAt(index)
            fireTableRowsDeleted(index, index)
            refresh()
        }

        override fun exchangeRows(first: Int, second: Int) {
            val moved = rows[first]
            rows[first] = rows[second]
            rows[second] = moved
            fireTableRowsUpdated(minOf(first, second), maxOf(first, second))
            refresh()
        }

        override fun canExchangeRows(first: Int, second: Int): Boolean = true
    }

    private val table = JBTable(model)

    /** What is asked for as it stands, a cell that is being written aside. */
    private fun current(): RattleSignature =
        RattleSignature(name.text.trim(), rows.map { RattleParameterChange(it.old, it.name, it.type, it.default) }, returned.text.trim())

    val signature: RattleSignature
        get() {
            if (table.isEditing) table.cellEditor?.stopCellEditing()
            return current()
        }

    init {
        title = RattleChangeSignatureHandler.TITLE
        val listener = object : DocumentAdapter() {
            override fun textChanged(event: DocumentEvent) = refresh()
        }
        name.document.addDocumentListener(listener)
        returned.document.addDocumentListener(listener)
        init()
        refresh()
    }

    private fun refresh() {
        preview.text = current().written(function.selfParameter?.text)
    }

    override fun createCenterPanel(): JComponent {
        table.setShowGrid(false)
        table.putClientProperty("terminateEditOnFocusLost", true)
        val parameters = ToolbarDecorator.createDecorator(table).createPanel()
        parameters.preferredSize = JBUI.size(520, 180)
        val panel = JPanel(BorderLayout(0, JBUI.scale(8)))
        panel.add(FormBuilder.createFormBuilder().addLabeledComponent(RattleBundle.message("change.signature.dialog.name.label"), name).addLabeledComponent(RattleBundle.message("change.signature.dialog.returns"), returned).panel, BorderLayout.NORTH)
        panel.add(parameters, BorderLayout.CENTER)
        panel.add(preview, BorderLayout.SOUTH)
        return panel
    }

    override fun getPreferredFocusedComponent(): JComponent = name

    override fun doValidate(): ValidationInfo? {
        val problem = RattleSignatureChanger.problem(project, function, current()) ?: return null
        return ValidationInfo(problem, if (problem == RattleBundle.message("change.signature.is.no.name.for.a.function", current().name)) name else table)
    }
}
