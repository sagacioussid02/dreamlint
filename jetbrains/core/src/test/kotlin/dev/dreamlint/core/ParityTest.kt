package dev.dreamlint.core

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Kotlin port must report exactly what dreamlint.py reports: same
 * counts, same findings, same strings, same order. Each corpus is scanned
 * by both and the JSON compared. Needs python3 on PATH (CI has it); the
 * test is skipped with a message when it isn't.
 */
class ParityTest {
    private val script = Paths.get(System.getProperty("dreamlint.py"))
    private val examples = Paths.get(System.getProperty("dreamlint.examples"))

    private fun python(): String? = listOf("python3", "python").firstOrNull { cmd ->
        runCatching { ProcessBuilder(cmd, "--version").start().waitFor(10, TimeUnit.SECONDS) }.getOrDefault(false)
    }

    private fun pythonJson(py: String, folder: Path, stale: Int): String {
        val code = """
            import json, sys
            from pathlib import Path
            sys.path.insert(0, ${pyStr(script.parent.toString())})
            import dreamlint
            r = dreamlint.run_scan(Path(${pyStr(folder.toString())}), $stale)
            keys = ["notes_scanned", "findings_total", "findings_blocking", "counts", "info_counts",
                    "proposed_notes", "ignored_log_fields", "skipped_template_titles"]
            out = {k: r[k] for k in keys}
            out["findings"] = [{"kind": f["kind"], "summary": f["summary"], "details": f["details"],
                                "info": f["info"], "tie": f["tie"]} for f in r["findings"]]
            print(json.dumps(out))
        """.trimIndent()
        val p = ProcessBuilder(py, "-c", code).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(60, TimeUnit.SECONDS)
        check(p.exitValue() == 0) { "python failed: $out" }
        return out.trim()
    }

    private fun pyStr(s: String) = "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'"

    private fun assertParity(folder: Path, stale: Int = 90) {
        val py = python() ?: run {
            println("SKIP parity: no python on PATH")
            return
        }
        val expected = pythonJson(py, folder, stale)
        val actual = DreamLint.toJson(DreamLint.runScan(folder, stale, today = LocalDate.now()))
        assertEquals(expected, actual, "Kotlin port differs from dreamlint.py on $folder")
    }

    private fun corpus(vararg files: Pair<String, String>): Path {
        val root = Files.createTempDirectory("dreamlint-parity")
        for ((name, text) in files) {
            val p = root.resolve(name)
            Files.createDirectories(p.parent)
            Files.writeString(p, text)
        }
        return root
    }

    @Test
    fun examples() {
        assertTrue(Files.isDirectory(examples), "examples folder missing: $examples")
        assertParity(examples, 3650)
        assertParity(examples, 30)
    }

    @Test
    fun duplicatesAndNearDuplicates() = assertParity(
        corpus(
            "2026-10-01.md" to "# Day one\n\nThe user prefers tea over coffee in the morning always.\n",
            "2026-10-02.md" to "# Day two\n\nThe user prefers tea over coffee in the morning always.\n\nDeploys go out on Tuesday after the review meeting ends.\n",
            "notes/deploy.md" to "# Deploy\n\nDeploys go out on Tuesday after the review meeting finishes.\n",
            "MEMORY.md" to "# Memory\n\nThe user prefers tea over coffee in the morning always.\n\n```\ncode block ignored ignored ignored\n```\n",
        ),
    )

    @Test
    fun contradictionsTiesAndScopes() = assertParity(
        corpus(
            "project-alpha.md" to "---\ndate: 2026-10-01\n---\n# Project Alpha\n\n- Status: in review\n- **Owner:** Dana\n",
            "project-alpha-update.md" to "---\ndate: 2026-11-01\n---\n# Project Alpha\n\n- Status: shipped\n",
            "project-beta.md" to "# Project Beta\n\n- Status: blocked\n- Owner — Lee\n",
            "MEMORY.md" to "---\ndate: 2026-11-01\n---\n# Memory\n\n## Project Beta\n- Owner: Kim\n\n## Preferences\n- Editor: vim\n",
            "2026-11-01.md" to "# Log\n\n## Preferences\n- Editor: neovim\n- Ticket: 0123456789abcdef0123\n",
        ),
    )

    @Test
    fun supersededTemplatesAndMarkers() = assertParity(
        corpus(
            "deploy-v1.md" to "---\ndate: 2026-09-01\n---\n# Deploy process\n\nRun the build then push to the main branch and tag it.\n",
            "deploy.md" to "---\ndate: 2026-11-01\n---\n# Deploy process\n\nRun the build then push to the main branch and tag the release.\n",
            "2026-10-01.md" to "# Daily log\n\nWorked on alpha.\n",
            "2026-10-02.md" to "# Daily log\n\nWorked on beta.\n",
            "2026-10-03.md" to "# Daily log\n\nWorked on gamma.\n",
            "2026-10-04.md" to "# Daily log\n\nThe old API is no longer used; moved to v2.\n",
        ),
    )

    @Test
    fun staleAndIgnores() = assertParity(
        corpus(
            "old.md" to "---\ndate: 2025-01-01\n---\n# Old topic\n\nSomething nobody mentions any more at all.\n",
            "referenced.md" to "---\ndate: 2025-01-01\n---\n# Kept\n\nStill relevant detail here for the team.\n",
            "new.md" to "---\ndate: 2026-11-01\n---\n# New\n\nSee referenced.md for details on this.\n",
            "node_modules/pkg/README.md" to "# Ignored\n\nThis should never be scanned by default.\n",
            "archive/x.md" to "# Archived\n\nExcluded by the ignore file pattern.\n",
            ".dreamlintignore" to "# comment\narchive/**\n",
        ),
        stale = 30,
    )

    @Test
    fun randomCorpora() {
        val sentences = listOf(
            "The user prefers tea over coffee in the morning.",
            "Deploys go out on Tuesday after the review meeting.",
            "Deploys go out on Tuesday after the weekly review meeting.",
            "Project alpha is waiting on the security review from the platform team.",
            "Keep answers short and use plain words with the client.",
            "The staging database moved to the new region last month.",
            "No longer use the old billing script; replaced by the new job.",
            "Café menus are reviewed on Fridays — naïve résumé tokens.",
        )
        val keys = listOf("Status", "Owner", "**Editor:**", "Region", "Ticket")
        val values = listOf("shipped", "in review", "blocked", "Dana", "Lee", "vim", "neovim", "eu-west", "0123456789abcdef01234567")
        val rnd = java.util.Random(42)
        repeat(5) { round ->
            val files = (1..12).map { i ->
                val dated = rnd.nextInt(3)
                val name = when (dated) {
                    0 -> "2026-${"%02d".format(rnd.nextInt(12) + 1)}-${"%02d".format(rnd.nextInt(28) + 1)}-$i.md"
                    1 -> "topic-$i.md"
                    else -> if (i == 1) "MEMORY.md" else "sub/note-$i.md"
                }
                val text = buildString {
                    if (rnd.nextBoolean()) append("---\ndate: 2025-${"%02d".format(rnd.nextInt(12) + 1)}-0${rnd.nextInt(9) + 1}\n---\n")
                    append("# ").append(listOf("Project Alpha", "Daily log", "Preferences", "Deploy", "Notes")[rnd.nextInt(5)]).append("\n\n")
                    repeat(rnd.nextInt(4) + 1) {
                        if (rnd.nextBoolean()) append("## ").append(listOf("Project Alpha", "Preferences", "Infra")[rnd.nextInt(3)]).append("\n")
                        append(sentences[rnd.nextInt(sentences.size)]).append("\n\n")
                        val k = keys[rnd.nextInt(keys.size)]
                        val sep = if (k.startsWith("**")) " " else listOf(": ", " — ", " – ")[rnd.nextInt(3)]
                        append("- ").append(k).append(sep).append(values[rnd.nextInt(values.size)]).append("\n\n")
                    }
                }
                name to text
            }
            assertParity(corpus(*files.toTypedArray()), if (round % 2 == 0) 90 else 400)
        }
    }

    @Test
    fun cleanCorpusHasNoFindings() {
        val root = corpus("a.md" to "---\ndate: 2026-12-01\n---\n# A\n\nOne clean fact about the project.\n")
        val r = DreamLint.runScan(root, 90, today = LocalDate.of(2026, 12, 26))
        assertEquals(0, r.findingsTotal)
        assertParity(root)
    }

    @Test
    fun locationsPointAtLines() {
        val r = DreamLint.runScan(examples, 3650)
        val contra = r.findings.first { it.kind == "contradiction" }
        assertTrue(contra.locations.any { it.role == "winner" })
        assertTrue(contra.locations.all { it.line >= 1 && it.rel.endsWith(".md") })
        val dup = r.findings.first { it.kind == "duplicate" }
        assertEquals("keep", dup.locations.first().role)
    }
}
