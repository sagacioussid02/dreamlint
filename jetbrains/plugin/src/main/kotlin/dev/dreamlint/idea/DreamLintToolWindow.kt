package dev.dreamlint.idea

import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import dev.dreamlint.core.DreamLint
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JPanel

class DreamLintToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = DreamLintPanel(project)
        val content = ContentFactory.getInstance().createContent(panel, "", false)
        content.setDisposer(panel)
        toolWindow.contentManager.addContent(content)
        panel.scan()
    }
}

/** One line in the list: a section header, a finding, or a detail under it. */
private class Row(val text: String, val finding: DreamLint.Finding? = null, val location: DreamLint.Location? = null) {
    override fun toString() = text
}

class DreamLintPanel(private val project: Project) : JPanel(BorderLayout()), com.intellij.openapi.Disposable {
    private val model = DefaultListModel<Row>()
    private val list = JBList(model)
    private val status = JBLabel("")
    private val upgrade = JButton("Unlock Pro").apply {
        isVisible = false
        addActionListener { Pro.requestLicense() }
    }

    init {
        val top = JPanel(FlowLayout(FlowLayout.LEFT))
        top.add(JButton("Scan memory").apply { addActionListener { scan() } })
        top.add(upgrade)
        top.add(status)
        add(top, BorderLayout.NORTH)
        add(JBScrollPane(list), BorderLayout.CENTER)
        list.border = JBUI.Borders.empty(4)
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) list.selectedValue?.let { navigate(it) }
            }
        })
        project.service<DreamLintService>().onResult({ show(it) }, this)
    }

    fun scan() {
        FileDocumentManager.getInstance().saveAllDocuments()
        status.text = "Scanning…"
        project.service<DreamLintService>().rescan()
    }

    private fun navigate(row: Row) {
        val f = row.finding ?: return
        val loc = row.location ?: f.locations.firstOrNull() ?: return
        val folder = project.service<DreamLintService>().memoryFolder() ?: return
        val vf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(folder.resolve(loc.rel)) ?: return
        OpenFileDescriptor(project, vf, maxOf(0, loc.line - 1), 0).navigate(true)
    }

    private fun show(result: DreamLint.Result?) {
        model.clear()
        if (result == null) {
            status.text = "No memory folder found. Set one in Settings › Tools › DreamLint."
            upgrade.isVisible = false
            return
        }
        val pro = Pro.licensed()
        val shown = result.findings.filter { pro || !Pro.isProFinding(it) }
        val hidden = result.findings.size - shown.size
        val headers = mapOf("duplicate" to "Duplicates", "contradiction" to "Contradictions", "superseded" to "Superseded", "stale" to "Stale")
        for (kind in DreamLint.CHECK_KINDS) {
            val items = shown.filter { it.kind == kind }
            if (items.isEmpty()) continue
            model.addElement(Row("${headers[kind]} (${items.size})"))
            for (f in items) {
                model.addElement(Row("   ${f.summary}", f))
                f.details.forEachIndexed { i, d ->
                    val loc = when {
                        f.kind == "superseded" && !f.info -> f.locations.lastOrNull()
                        f.kind == "duplicate" && f.details.size == 1 -> f.locations.firstOrNull()
                        else -> f.locations.getOrNull(i)
                    }
                    model.addElement(Row("        $d", f, loc))
                }
            }
        }
        if (hidden > 0) {
            model.addElement(Row(""))
            model.addElement(Row("$hidden more finding${if (hidden == 1) "" else "s"} with DreamLint Pro: ${Pro.PRO_RULES.joinToString(", ")}."))
        }
        if (model.isEmpty) model.addElement(Row("No findings. The memory folder is clean."))
        upgrade.isVisible = hidden > 0
        status.text = "${result.notesScanned} notes · ${result.findings.size} findings · proposed ${result.proposedNotes} notes"
    }

    override fun dispose() {}
}
