package dev.dreamlint.idea

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import dev.dreamlint.core.DreamLint
import java.nio.file.Path

/**
 * Highlights DreamLint findings on the lines they cite, in Markdown files
 * inside the memory folder. Free users see exact duplicates, stale notes
 * and historical markers; Pro users also see near-duplicates,
 * contradictions and superseded notes.
 */
class DreamLintAnnotator : ExternalAnnotator<DreamLintAnnotator.Info, List<DreamLintAnnotator.Mark>>() {
    class Info(val file: PsiFile, val path: Path, val folder: Path, val document: Document)
    class Mark(val line: Int, val severity: HighlightSeverity, val message: String)

    override fun collectInformation(file: PsiFile): Info? {
        val vf = file.virtualFile ?: return null
        if (!vf.isInLocalFileSystem) return null
        val folder = file.project.service<DreamLintService>().memoryFolder() ?: return null
        val path = vf.toNioPath().normalize()
        if (!path.startsWith(folder)) return null
        val doc = PsiDocumentManager.getInstance(file.project).getDocument(file) ?: return null
        return Info(file, path, folder, doc)
    }

    override fun doAnnotate(info: Info): List<Mark> {
        val result = info.file.project.service<DreamLintService>().result() ?: return emptyList()
        val rel = info.folder.relativize(info.path).joinToString("/") { it.toString() }
        val pro = Pro.licensed()
        val marks = mutableListOf<Mark>()
        for (f in result.findings) {
            if (Pro.isProFinding(f) && !pro) continue
            for (loc in f.locations) {
                if (loc.rel != rel || loc.role == "keep" || loc.role == "winner" || loc.role == "newer") continue
                val severity = when {
                    f.info -> HighlightSeverity.WEAK_WARNING
                    f.kind == "stale" -> HighlightSeverity.WEAK_WARNING
                    else -> HighlightSeverity.WARNING
                }
                marks += Mark(loc.line, severity, message(f, loc))
            }
        }
        return marks
    }

    private fun message(f: DreamLint.Finding, loc: DreamLint.Location): String {
        val head = when (f.kind) {
            "duplicate" -> "DreamLint: duplicate"
            "contradiction" -> if (f.tie) "DreamLint: contradiction (same date, review)" else "DreamLint: contradicted by a newer note"
            "superseded" -> if (f.info) "DreamLint: historical marker" else "DreamLint: superseded by a newer note"
            else -> "DreamLint: stale"
        }
        val details = if (f.details.isEmpty()) "" else "\n" + f.details.joinToString("\n")
        return "$head — ${f.summary}$details"
    }

    override fun apply(file: PsiFile, marks: List<Mark>, holder: AnnotationHolder) {
        val doc = PsiDocumentManager.getInstance(file.project).getDocument(file) ?: return
        for (m in marks) {
            val idx = m.line - 1
            if (idx < 0 || idx >= doc.lineCount) continue
            val range = TextRange(doc.getLineStartOffset(idx), doc.getLineEndOffset(idx))
            if (range.isEmpty) continue
            holder.newAnnotation(m.severity, m.message.lineSequence().first()).tooltip(
                m.message.lines().joinToString("<br>") { com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(it) },
            ).range(range).create()
        }
    }
}
