package dev.dreamlint.idea

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import dev.dreamlint.core.DreamLint
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Runs DreamLint on the project's memory folder and caches the result. The
 * cache is dropped whenever a Markdown file changes on disk, so the inline
 * highlights and the tool window always match the saved notes. Scans are
 * read-only, like the CLI.
 */
@Service(Service.Level.PROJECT)
class DreamLintService(private val project: Project) : Disposable {
    @Volatile private var cached: DreamLint.Result? = null
    private val listeners = CopyOnWriteArrayList<(DreamLint.Result?) -> Unit>()

    init {
        project.messageBus.connect(this).subscribe(
            VirtualFileManager.VFS_CHANGES,
            object : BulkFileListener {
                override fun after(events: List<VFileEvent>) {
                    if (events.any { it.path.endsWith(".md", ignoreCase = true) || it.path.endsWith(DreamLint.IGNORE_FILE) }) {
                        cached = null
                    }
                }
            },
        )
    }

    fun onResult(listener: (DreamLint.Result?) -> Unit, parent: Disposable) {
        listeners += listener
        com.intellij.openapi.util.Disposer.register(parent) { listeners -= listener }
    }

    /** The memory folder: the setting if set, else the first folder that looks like one. */
    fun memoryFolder(): Path? {
        val settings = project.service<DreamLintSettings>().state
        val base = project.guessProjectDir()?.toNioPath()
        val configured = settings.folder?.trim().orEmpty()
        if (configured.isNotEmpty()) {
            val p = Paths.get(configured).let { if (it.isAbsolute || base == null) it else base.resolve(it) }.normalize()
            return p.takeIf { Files.isDirectory(it) }
        }
        base ?: return null
        val candidates = listOf(base, base.resolve("memory"), base.resolve(".claude").resolve("memory"), base.resolve("notes"))
        return candidates.firstOrNull { Files.isRegularFile(it.resolve("MEMORY.md")) }
            ?: candidates.drop(1).firstOrNull { Files.isDirectory(it) }
    }

    /** Cached result, or a fresh scan. Call off the UI thread. */
    fun result(): DreamLint.Result? {
        cached?.let { return it }
        val folder = memoryFolder() ?: return null
        val settings = project.service<DreamLintSettings>().state
        val excludes = settings.excludes.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
        val r = DreamLint.runScan(folder, settings.staleDays, exclude = excludes)
        cached = r
        return r
    }

    /** Rescan in the background and tell the tool window. */
    fun rescan() {
        cached = null
        ApplicationManager.getApplication().executeOnPooledThread {
            val r = runCatching { result() }.getOrNull()
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                listeners.forEach { it(r) }
                // Refresh the inline highlights in open Markdown files.
                com.intellij.codeInsight.daemon.DaemonCodeAnalyzer.getInstance(project).restart()
            }
        }
    }

    fun invalidate() {
        cached = null
    }

    override fun dispose() {
        listeners.clear()
    }
}
