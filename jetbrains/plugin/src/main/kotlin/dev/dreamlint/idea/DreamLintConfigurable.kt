package dev.dreamlint.idea

import com.intellij.openapi.components.service
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.rows

/** Settings › Tools › DreamLint */
class DreamLintConfigurable(private val project: Project) : BoundConfigurable("DreamLint") {
    override fun createPanel(): DialogPanel {
        val s = project.service<DreamLintSettings>().state
        return panel {
            row("Memory folder:") {
                textField()
                    .bindText({ s.folder.orEmpty() }, { s.folder = it })
                    .align(AlignX.FILL)
                    .comment("Absolute or relative to the project. Blank: the project root, memory/, .claude/memory or notes/, whichever has MEMORY.md first.")
            }
            row("Stale after (days):") {
                intTextField(1..36500).bindIntText({ s.staleDays }, { s.staleDays = it })
            }
            row("Exclude globs:") {
                textArea().rows(3).bindText({ s.excludes.orEmpty() }, { s.excludes = it }).align(AlignX.FILL)
                    .comment("One per line, relative to the memory folder, e.g. archive/**. Added to .dreamlintignore.")
            }
            row {
                text("Pro adds: ${Pro.PRO_RULES.joinToString(", ")}. Status: ${if (Pro.licensed()) "licensed" else "free"}.")
            }
        }
    }

    override fun apply() {
        super.apply()
        project.service<DreamLintService>().rescan()
    }
}
