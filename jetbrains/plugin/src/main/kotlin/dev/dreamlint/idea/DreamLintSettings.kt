package dev.dreamlint.idea

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/** Per-project settings, stored in .idea/dreamlint.xml. */
@Service(Service.Level.PROJECT)
@State(name = "DreamLintSettings", storages = [Storage("dreamlint.xml")])
class DreamLintSettings : SimplePersistentStateComponent<DreamLintSettings.Settings>(Settings()) {
    class Settings : BaseState() {
        /** Memory folder: absolute, or relative to the project. Blank = auto-detect. */
        var folder by string("")
        var staleDays by property(90)
        /** Extra exclude globs, one per line (added to .dreamlintignore). */
        var excludes by string("")
    }
}
