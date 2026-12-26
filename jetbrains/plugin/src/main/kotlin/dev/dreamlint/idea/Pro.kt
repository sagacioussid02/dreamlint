package dev.dreamlint.idea

import dev.dreamlint.core.DreamLint
import dev.dreamlint.idea.license.CheckLicense

/**
 * Freemium split. Free: exact duplicates, stale notes and historical
 * markers, in the tool window and inline. Pro (paid on JetBrains
 * Marketplace): the three checks that catch memory going wrong quietly:
 * near-duplicates, contradictions (with the newest value marked) and
 * superseded notes.
 */
object Pro {
    val PRO_RULES = listOf("Near-duplicate paragraphs", "Contradicting facts, newest value marked", "Superseded notes")

    /** True only with a verified JetBrains license; unknown (null) counts as not yet. */
    fun licensed(): Boolean = CheckLicense.isLicensed() == true

    fun isProFinding(f: DreamLint.Finding): Boolean = when {
        f.info -> false
        f.kind == "duplicate" -> f.summary.startsWith("near-duplicate")
        f.kind == "contradiction" || f.kind == "superseded" -> true
        else -> false
    }

    fun requestLicense() = CheckLicense.requestLicense(
        "DreamLint Pro shows near-duplicates, contradictions and superseded notes in your memory folder.",
    )
}
