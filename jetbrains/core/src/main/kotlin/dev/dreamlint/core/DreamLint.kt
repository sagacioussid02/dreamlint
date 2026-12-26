package dev.dreamlint.core

import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil

/**
 * Kotlin port of dreamlint.py (the CLI in the repo root), so the JetBrains
 * plugin runs the same deterministic checks with no Python needed.
 *
 * Parity with the CLI is the contract: same notes, same findings, same
 * summary and detail strings, in the same order. ParityTest runs both on the
 * example corpus and the test fixtures and compares the JSON. When you
 * change a rule in dreamlint.py, change it here too.
 *
 * Unlike the CLI, every finding also carries structured locations
 * (file + line + role), which the IDE uses to highlight lines and navigate.
 */
object DreamLint {
    const val COVERAGE_LINE =
        "Coverage: deterministic checks only (duplicates, structured contradictions, " +
            "superseded, stale). Semantic contradictions are not checked in v1."

    const val NEAR_DUP_THRESHOLD = 0.85
    const val MIN_PARAGRAPH_TOKENS = 4
    val HISTORICAL_MARKERS = listOf("superseded", "no longer", "moved to", "replaced by")
    val PRIORITY_FILES = setOf("memory.md")
    const val SUPERSEDE_OVERLAP = 0.5
    const val TEMPLATE_TITLE_NOTES = 3
    val CHECK_KINDS = listOf("duplicate", "contradiction", "superseded", "stale")
    val DEFAULT_IGNORED_DIRS = setOf("node_modules", "venv", "dist", "build", "__pycache__", "site-packages")
    const val IGNORE_FILE = ".dreamlintignore"
    const val MAX_FACT_VALUES = 5
    const val MAX_VALUE_CHARS = 120

    // (?U): Unicode classes, like Python 3's str regexes.
    private val DATE_RE = Regex("(?U)\\b(\\d{4})-(\\d{2})-(\\d{2})\\b")
    private val TOKEN_RE = Regex("[a-z0-9']+")
    private val BULLET_RE = Regex("(?U)^\\s*(?:[-*+]|\\d+[.)])\\s+(.*\\S)\\s*$")
    private val BOLD_CLAIM_RE = Regex("(?U)^\\*\\*(.+?)\\*\\*\\s*(?::|—|–|-)?\\s*(.+)$")
    private val KV_CLAIM_RE = Regex("(?U)^([^:—–]{2,60}?)\\s*(?::|—|–)\\s+(.+)$")
    private val HEADING_RE = Regex("(?U)^(#{1,6})\\s+(.*\\S)\\s*$")
    private val H1_RE = Regex("(?U)^#\\s+(.*\\S)\\s*$")
    private val FRONTMATTER_DATE_RE = Regex("(?U)(?m)^date:\\s*\"?(\\d{4}-\\d{2}-\\d{2})")
    private val RULE_ONLY_RE = Regex("(?U)[#>\\s\\-=*_]+")
    private val ID_TOKEN_RE = Regex("^[0-9a-f]{16,}$|^[0-9a-f]{8}-[0-9a-f-]{27,}$")
    private val WS_RE = Regex("(?U)\\s+")
    private val LINE_BREAK_RE = Regex("\r\n|[\n\r\u000b\u000c\u001c\u001d\u001e\u0085\u2028\u2029]")
    private val SUPERSEDED_IN_RE = Regex("in (\\S+) \\(")

    // ------------------------------------------------------------ model

    class Paragraph(val note: Note, val line: Int, val text: String, val norm: String, val tokens: Set<String>)

    class Claim(
        val note: Note,
        val line: Int,
        val key: String,
        val keyRaw: String,
        val value: String,
        val valueRaw: String,
        val subject: String = "",
    )

    class Note(val path: Path, val rel: String, val text: String, val noteDate: LocalDate?, val journal: Boolean) {
        var paragraphs: List<Paragraph> = emptyList()
        var claims: List<Claim> = emptyList()

        val lines: List<String> by lazy { splitLines(text) }

        val title: String by lazy {
            lines.firstNotNullOfOrNull { H1_RE.find(it) }?.let { normalizeKey(it.groupValues[1]) }
                ?: normalizeKey(stem(path.fileName.toString()))
        }

        val bodyTokens: Set<String> by lazy {
            var t = text
            if (t.startsWith("---")) {
                val end = t.indexOf("\n---", 3)
                if (end != -1) t = t.substring(end + 4)
            }
            tokenSet(splitLines(t).filterNot { HEADING_RE.matches(it) }.joinToString("\n"))
        }
    }

    /** Where a finding points. role: keep, drop, winner, older, tie, marker, newer, note. */
    data class Location(val rel: String, val line: Int, val role: String)

    data class Finding(
        val kind: String,
        val summary: String,
        val details: List<String> = emptyList(),
        val info: Boolean = false,
        val tie: Boolean = false,
        val locations: List<Location> = emptyList(),
    )

    data class Result(
        val folder: String,
        val notesScanned: Int,
        val findings: List<Finding>,
        val findingsBlocking: Int,
        val failOn: List<String>,
        val counts: Map<String, Int>,
        val infoCounts: Map<String, Int>,
        val proposedNotes: Int,
        val ignoredLogFields: Int,
        val skippedTemplateTitles: Int,
        val notes: List<Note>,
    ) {
        val findingsTotal: Int get() = findings.size
    }

    // ------------------------------------------------------------ helpers

    /** Python's str.splitlines(): no trailing empty line. */
    fun splitLines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val parts = text.split(LINE_BREAK_RE)
        return if (parts.last().isEmpty()) parts.dropLast(1) else parts
    }

    private fun pySplit(s: String): List<String> = s.trim().split(WS_RE).filter { it.isNotEmpty() }

    private fun stem(name: String): String {
        val i = name.lastIndexOf('.')
        return if (i > 0) name.substring(0, i) else name
    }

    fun normalizeText(text: String): String = TOKEN_RE.findAll(text.lowercase()).joinToString(" ") { it.value }

    fun tokenSet(text: String): Set<String> = TOKEN_RE.findAll(text.lowercase()).map { it.value }.toHashSet()

    fun normalizeKey(text: String): String =
        pySplit(text.lowercase().replace("**", " ")).joinToString(" ").trim(' ', ':', '—', '–', '-')

    fun normalizeValue(text: String): String =
        pySplit(text.trim().trim('`', '"', '\'').lowercase()).joinToString(" ").trimEnd('.')

    private fun parseDate(y: String, m: String, d: String): LocalDate? =
        try {
            LocalDate.of(y.toInt(), m.toInt(), d.toInt())
        } catch (_: Exception) {
            null
        }

    private fun firstDateIn(text: String): LocalDate? =
        DATE_RE.find(text)?.let { parseDate(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }

    private fun frontmatterDate(text: String): LocalDate? {
        if (!text.startsWith("---")) return null
        val end = text.indexOf("\n---", 3)
        val block = if (end != -1) text.substring(3, end) else text.substring(3, minOf(text.length, 2000))
        return FRONTMATTER_DATE_RE.find(block)?.let { firstDateIn(it.groupValues[1]) }
    }

    fun isJournal(path: Path): Boolean {
        val m = DATE_RE.find(path.fileName.toString()) ?: return false
        return parseDate(m.groupValues[1], m.groupValues[2], m.groupValues[3]) != null
    }

    fun noteDateFor(path: Path, text: String): LocalDate? {
        frontmatterDate(text)?.let { return it }
        DATE_RE.find(path.fileName.toString())?.let { m ->
            parseDate(m.groupValues[1], m.groupValues[2], m.groupValues[3])?.let { return it }
        }
        firstDateIn(text)?.let { return it }
        return try {
            Instant.ofEpochMilli(Files.getLastModifiedTime(path).toMillis()).atZone(ZoneId.systemDefault()).toLocalDate()
        } catch (_: Exception) {
            null
        }
    }

    // ------------------------------------------------------------ parsing

    fun splitParagraphs(note: Note): List<Paragraph> {
        val out = mutableListOf<Paragraph>()
        val buf = mutableListOf<String>()
        var bufStart = 0
        var inFence = false
        fun flush() {
            if (buf.isEmpty()) return
            val raw = buf.joinToString("\n").trim()
            if (raw.isNotEmpty() && !RULE_ONLY_RE.matches(raw)) {
                val norm = normalizeText(raw)
                if (pySplit(norm).isNotEmpty()) out += Paragraph(note, bufStart, raw, norm, tokenSet(raw))
            }
        }
        note.lines.forEachIndexed { idx, line ->
            val i = idx + 1
            if (line.trim().startsWith("```")) {
                flush(); buf.clear(); inFence = !inFence
                return@forEachIndexed
            }
            if (inFence) return@forEachIndexed
            if (line.trim().isEmpty()) {
                flush(); buf.clear()
                return@forEachIndexed
            }
            if (buf.isEmpty()) bufStart = i
            buf += line
        }
        flush()
        return out
    }

    fun extractClaims(note: Note): List<Claim> {
        val claims = mutableListOf<Claim>()
        val sectioned = note.journal || note.path.fileName.toString().lowercase() in PRIORITY_FILES
        val base = if (sectioned) "" else note.title
        var subject = base
        note.lines.forEachIndexed { idx, line ->
            val i = idx + 1
            val h = HEADING_RE.matchEntire(line)
            if (h != null) {
                if (sectioned) subject = if (h.groupValues[1].length == 1) base else normalizeKey(h.groupValues[2])
                return@forEachIndexed
            }
            val m = BULLET_RE.matchEntire(line) ?: return@forEachIndexed
            val body = m.groupValues[1].trim()
            val claim: Pair<String, String>? = BOLD_CLAIM_RE.matchEntire(body)?.let { it.groupValues[1] to it.groupValues[2] }
                ?: KV_CLAIM_RE.matchEntire(body)?.takeIf { pySplit(it.groupValues[1]).size <= 6 }
                    ?.let { it.groupValues[1] to it.groupValues[2] }
            if (claim == null) return@forEachIndexed
            val keyRaw = claim.first.trim()
            val valueRaw = claim.second.trim()
            val key = normalizeKey(keyRaw)
            if (key.length < 2 || valueRaw.isEmpty()) return@forEachIndexed
            claims += Claim(note, i, key, keyRaw, normalizeValue(valueRaw), valueRaw, subject)
        }
        return claims
    }

    fun readIgnoreFile(root: Path): List<String> =
        try {
            splitLines(Files.readString(root.resolve(IGNORE_FILE))).map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        } catch (_: Exception) {
            emptyList()
        }

    /** Python fnmatch.fnmatchcase: * and ? cross '/', [seq] and [!seq] supported. */
    fun fnmatch(name: String, pattern: String): Boolean = globRegex(pattern).matches(name)

    private val globCache = HashMap<String, Regex>()

    private fun globRegex(pat: String): Regex = globCache.getOrPut(pat) {
        val sb = StringBuilder()
        var i = 0
        while (i < pat.length) {
            val c = pat[i]
            i++
            when (c) {
                '*' -> sb.append("[\\s\\S]*")
                '?' -> sb.append("[\\s\\S]")
                '[' -> {
                    var j = i
                    if (j < pat.length && pat[j] == '!') j++
                    if (j < pat.length && pat[j] == ']') j++
                    while (j < pat.length && pat[j] != ']') j++
                    if (j >= pat.length) {
                        sb.append("\\[")
                    } else {
                        var stuff = pat.substring(i, j).replace("\\", "\\\\")
                        i = j + 1
                        stuff = when {
                            stuff.startsWith("!") -> "^" + stuff.substring(1)
                            stuff.startsWith("^") -> "\\" + stuff
                            else -> stuff
                        }
                        sb.append('[').append(stuff).append(']')
                    }
                }
                else -> sb.append(Regex.escape(c.toString()))
            }
        }
        Regex(sb.toString())
    }

    fun isExcluded(rel: String, patterns: List<String>): Boolean = patterns.any { p ->
        val pat = p.trimStart('/')
        val bare = pat.trimEnd('/')
        fnmatch(rel, pat) || fnmatch(rel, bare) || fnmatch(rel, "$bare/*")
    }

    private fun posixRel(root: Path, p: Path): String = root.relativize(p).joinToString("/") { it.toString() }

    /** Python Path ordering: compare path parts one by one. */
    private val pathOrder = Comparator<List<String>> { a, b ->
        for (k in 0 until minOf(a.size, b.size)) {
            val c = a[k].compareTo(b[k])
            if (c != 0) return@Comparator c
        }
        a.size.compareTo(b.size)
    }

    fun iterMarkdown(root: Path, exclude: List<String>, defaultIgnores: Boolean = true): List<Path> {
        val found = mutableListOf<Path>()
        fun walk(dir: Path) {
            val entries = try {
                Files.newDirectoryStream(dir).use { it.toList() }
            } catch (_: Exception) {
                return
            }
            for (e in entries) {
                val name = e.fileName.toString()
                if (Files.isDirectory(e)) {
                    if (defaultIgnores && (name.startsWith(".") || name in DEFAULT_IGNORED_DIRS)) continue
                    if (isExcluded(posixRel(root, e), exclude)) continue
                    walk(e)
                } else if (name.lowercase().endsWith(".md")) {
                    if (isExcluded(posixRel(root, e), exclude)) continue
                    found.add(e)
                }
            }
        }
        walk(root)
        return found.sortedWith(compareBy(pathOrder) { p: Path -> p.map { it.toString() } })
    }

    private fun readText(path: Path): String? = try {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        decoder.decode(java.nio.ByteBuffer.wrap(Files.readAllBytes(path))).toString()
    } catch (_: Exception) {
        null
    }

    fun loadNotes(root: Path, exclude: List<String> = emptyList(), defaultIgnores: Boolean = true): List<Note> {
        val patterns = exclude + readIgnoreFile(root)
        val notes = mutableListOf<Note>()
        for (path in iterMarkdown(root, patterns, defaultIgnores)) {
            if (!Files.isRegularFile(path)) continue
            val text = readText(path) ?: continue
            val note = Note(path, posixRel(root, path), text, noteDateFor(path, text), isJournal(path))
            note.paragraphs = splitParagraphs(note)
            note.claims = extractClaims(note)
            notes += note
        }
        return notes
    }

    // ------------------------------------------------------------ checks

    private fun isPriority(n: Note) = n.path.fileName.toString().lowercase() in PRIORITY_FILES

    /** Lower is a better keeper: priority file first, then newest note. */
    private val keepRank: Comparator<Paragraph> = compareBy<Paragraph> { if (isPriority(it.note)) 0 else 1 }
        .thenByDescending { it.note.noteDate ?: LocalDate.MIN }
        .thenBy { it.note.rel }
        .thenBy { it.line }

    private fun loc(p: Paragraph) = "${p.note.rel}:${p.line}"

    private fun jaccard(a: Set<String>, b: Set<String>): Double {
        val inter = a.count { it in b }
        val union = a.size + b.size - inter
        return if (union == 0) 0.0 else inter.toDouble() / union
    }

    /** Python's f"{x:.0%}". */
    private fun percent(x: Double): String = BigDecimal(x * 100).setScale(0, RoundingMode.HALF_EVEN).toPlainString() + "%"

    fun checkDuplicates(notes: List<Note>): List<Finding> {
        val findings = mutableListOf<Finding>()
        val substantive = notes.flatMap { it.paragraphs }.filter { it.tokens.size >= MIN_PARAGRAPH_TOKENS }

        val byNorm = LinkedHashMap<String, MutableList<Paragraph>>()
        for (p in substantive) byNorm.getOrPut(p.norm) { mutableListOf() } += p
        val inExact = HashSet<Paragraph>()
        for ((_, group) in byNorm) {
            if (group.size <= 1) continue
            inExact += group
            val sorted = group.sortedWith(keepRank)
            val keeper = sorted.first()
            val copies = sorted.drop(1)
            findings += Finding(
                "duplicate",
                "exact duplicate paragraph in ${sorted.size} places: ${sorted.joinToString(", ") { loc(it) }}",
                listOf("keep ${loc(keeper)}") + copies.map { "drop copy at ${loc(it)}" },
                locations = listOf(Location(keeper.note.rel, keeper.line, "keep")) + copies.map { Location(it.note.rel, it.line, "drop") },
            )
        }

        val pool = substantive.filter { it !in inExact && it.tokens.isNotEmpty() }
        for ((i, j) in nearDuplicatePairs(pool, NEAR_DUP_THRESHOLD)) {
            val a = pool[i]
            val b = pool[j]
            if (a.note === b.note) continue
            val sim = jaccard(a.tokens, b.tokens)
            val keeper = if (keepRank.compare(a, b) <= 0) a else b
            val other = if (keeper === a) b else a
            findings += Finding(
                "duplicate",
                "near-duplicate paragraphs (${percent(sim)} similar): ${loc(a)} ≈ ${loc(b)}",
                listOf("keep ${loc(keeper)}"),
                locations = listOf(Location(keeper.note.rel, keeper.line, "keep"), Location(other.note.rel, other.line, "drop")),
            )
        }
        return findings
    }

    /** Exact prefix-filtered all-pairs Jaccard join, as in dreamlint.py. */
    fun nearDuplicatePairs(pool: List<Paragraph>, threshold: Double): List<Pair<Int, Int>> {
        val freq = HashMap<String, Int>()
        for (p in pool) for (t in p.tokens) freq[t] = (freq[t] ?: 0) + 1
        val index = LinkedHashMap<String, MutableList<Int>>()
        pool.forEachIndexed { i, p ->
            val toks = p.tokens.sortedWith(compareBy<String> { freq[it]!! }.thenBy { it })
            val prefix = toks.size - ceil(threshold * toks.size).toInt() + 1
            for (t in toks.take(maxOf(prefix, 0))) index.getOrPut(t) { mutableListOf() } += i
        }
        val candidates = HashSet<Long>()
        for (ids in index.values) for (x in ids.indices) for (y in x + 1 until ids.size) {
            candidates += (ids[x].toLong() shl 32) or ids[y].toLong()
        }
        val pairs = mutableListOf<Pair<Int, Int>>()
        for (c in candidates) {
            val i = (c shr 32).toInt()
            val j = (c and 0xffffffffL).toInt()
            val a = pool[i].tokens
            val b = pool[j].tokens
            val small = minOf(a.size, b.size)
            val large = maxOf(a.size, b.size)
            if (small < threshold * large) continue
            if (jaccard(a, b) >= threshold) pairs += i to j
        }
        return pairs.sortedWith(compareBy({ it.first }, { it.second }))
    }

    fun isFactClaim(c: Claim): Boolean {
        if (c.value.length > MAX_VALUE_CHARS) return false
        val tokens = pySplit(c.value)
        return !(tokens.size == 1 && ID_TOKEN_RE.matches(tokens[0]))
    }

    fun checkContradictions(notes: List<Note>): Pair<List<Finding>, Int> {
        val findings = mutableListOf<Finding>()
        var ignored = 0
        val byKey = HashMap<Pair<String, String>, MutableList<Claim>>()
        for (n in notes) for (c in n.claims) if (isFactClaim(c)) byKey.getOrPut(c.subject to c.key) { mutableListOf() } += c
        val keys = byKey.keys.sortedWith(compareBy({ it.first }, { it.second }))
        for (k in keys) {
            val claims = byKey[k]!!
            val values = claims.map { it.value }.toSet()
            val files = claims.map { it.note.rel }.toSet()
            if (values.size > MAX_FACT_VALUES) {
                ignored++
                continue
            }
            if (values.size < 2 || files.size < 2) continue
            val ordered = claims.sortedWith(compareBy<Claim> { it.note.noteDate ?: LocalDate.MIN }.thenBy { it.note.rel }.thenBy { it.line })
            val winner = ordered.last()
            val newest = winner.note.noteDate
            val newestValues = claims.filter { it.note.noteDate == newest }.map { it.value }.toSet()
            val tie = newest == null || newestValues.size > 1
            val details = mutableListOf<String>()
            val locations = mutableListOf<Location>()
            for (c in ordered) {
                val d = c.note.noteDate?.toString() ?: "unknown date"
                val mark: String
                val role: String
                if (tie) {
                    mark = if (c.note.noteDate == newest) " ← tie, review" else ""
                    role = if (c.note.noteDate == newest) "tie" else "older"
                } else {
                    mark = if (c === winner) " ← wins (newest)" else ""
                    role = if (c === winner) "winner" else "older"
                }
                details += "${c.note.rel}:${c.line} ($d): ${c.valueRaw}$mark"
                locations += Location(c.note.rel, c.line, role)
            }
            val about = if (k.first.isNotEmpty()) " (${k.first})" else ""
            findings += Finding("contradiction", "\"${k.second}\"$about stated with ${values.size} different values", details, tie = tie, locations = locations)
        }
        return findings to ignored
    }

    private fun coversSameContent(old: Note, new: Note): Boolean {
        val a = old.bodyTokens
        val b = new.bodyTokens
        if (a.isNotEmpty() && b.isNotEmpty() && jaccard(a, b) >= SUPERSEDE_OVERLAP) return true
        if (old.journal && new.journal) return false
        val newValues = HashMap<String, String>()
        for (c in new.claims) newValues[c.key] = c.value
        return old.claims.any { it.key in newValues && newValues[it.key] != it.value }
    }

    fun checkSuperseded(notes: List<Note>): Pair<List<Finding>, Int> {
        val findings = mutableListOf<Finding>()
        var skipped = 0
        for (n in notes) {
            n.lines.forEachIndexed { idx, line ->
                val low = line.lowercase()
                val marker = HISTORICAL_MARKERS.firstOrNull { it in low } ?: return@forEachIndexed
                findings += Finding(
                    "superseded",
                    "historical marker '$marker' at ${n.rel}:${idx + 1} (info)",
                    listOf(line.trim().take(120)),
                    info = true,
                    locations = listOf(Location(n.rel, idx + 1, "marker")),
                )
            }
        }
        val byTitle = HashMap<String, MutableList<Note>>()
        for (n in notes) if (n.title.isNotEmpty()) byTitle.getOrPut(n.title) { mutableListOf() } += n
        for (title in byTitle.keys.sorted()) {
            val group = byTitle[title]!!
            if (group.size < 2) continue
            if (group.size > TEMPLATE_TITLE_NOTES) {
                skipped++
                continue
            }
            val dated = group.filter { it.noteDate != null }
            if (dated.size < 2) continue
            val newest = dated.maxWithOrNull(compareBy<Note> { it.noteDate!! }.thenBy { it.rel })!!
            for (n in dated) {
                if (n !== newest && n.noteDate!! < newest.noteDate!! && coversSameContent(n, newest)) {
                    findings += Finding(
                        "superseded",
                        "\"$title\" in ${n.rel} (${n.noteDate}) is covered again by a newer note",
                        listOf("newer: ${newest.rel} (${newest.noteDate})"),
                        locations = listOf(Location(n.rel, 1, "older"), Location(newest.rel, 1, "newer")),
                    )
                }
            }
        }
        return findings to skipped
    }

    fun checkStale(notes: List<Note>, staleDays: Int, today: LocalDate): List<Finding> {
        val findings = mutableListOf<Finding>()
        for (n in notes) {
            val d = n.noteDate ?: continue
            val age = java.time.temporal.ChronoUnit.DAYS.between(d, today)
            if (age <= staleDays) continue
            val name = n.path.fileName.toString()
            val referenced = notes.any { o ->
                o !== n && o.noteDate != null && o.noteDate > d && (name in o.text || o.title == n.title)
            }
            if (referenced) continue
            findings += Finding(
                "stale",
                "${n.rel} is $age days old (dated $d) and no newer note references or updates it — review prompt, not a verdict",
                emptyList(),
                locations = listOf(Location(n.rel, 1, "note")),
            )
        }
        return findings
    }

    fun proposedNoteCount(notes: List<Note>, findings: List<Finding>): Int {
        val removable = HashSet<String>()
        for (f in findings) if (f.kind == "superseded" && !f.info) SUPERSEDED_IN_RE.find(f.summary)?.let { removable += it.groupValues[1] }
        val substantive = notes.associate { n -> n.rel to n.paragraphs.filter { it.tokens.size >= MIN_PARAGRAPH_TOKENS } }
        val byNorm = LinkedHashMap<String, MutableList<Paragraph>>()
        for (n in notes) for (p in substantive[n.rel]!!) byNorm.getOrPut(p.norm) { mutableListOf() } += p
        val keptElsewhere = HashSet<Pair<String, String>>()
        for ((_, group) in byNorm) if (group.size > 1) group.sortedWith(keepRank).drop(1).forEach { keptElsewhere += it.note.rel to it.norm }
        for (n in notes) {
            val paras = substantive[n.rel]!!
            if (n.claims.isNotEmpty()) continue
            if (paras.isNotEmpty() && paras.all { (n.rel to it.norm) in keptElsewhere }) removable += n.rel
        }
        return maxOf(0, notes.size - removable.size)
    }

    fun runScan(
        root: Path,
        staleDays: Int = 90,
        failOn: List<String> = CHECK_KINDS,
        exclude: List<String> = emptyList(),
        defaultIgnores: Boolean = true,
        today: LocalDate = LocalDate.now(),
    ): Result {
        val notes = loadNotes(root, exclude, defaultIgnores)
        val findings = mutableListOf<Finding>()
        findings += checkDuplicates(notes)
        val (contra, ignored) = checkContradictions(notes)
        findings += contra
        val (superseded, skipped) = checkSuperseded(notes)
        findings += superseded
        findings += checkStale(notes, staleDays, today)
        val proposed = proposedNoteCount(notes, findings)
        return Result(
            folder = root.toString(),
            notesScanned = notes.size,
            findings = findings,
            findingsBlocking = findings.count { !it.info && it.kind in failOn },
            failOn = failOn,
            counts = CHECK_KINDS.associateWith { k -> findings.count { it.kind == k && !it.info } },
            infoCounts = CHECK_KINDS.associateWith { k -> findings.count { it.kind == k && it.info } },
            proposedNotes = proposed,
            ignoredLogFields = ignored,
            skippedTemplateTitles = skipped,
            notes = notes,
        )
    }

    /** Same shape as `dreamlint --format json` (without the CLI-only folder path), for parity tests. */
    fun toJson(r: Result): String {
        fun s(x: String) = buildString {
            append('"')
            for (ch in x) when {
                ch == '"' -> append("\\\"")
                ch == '\\' -> append("\\\\")
                ch == '\n' -> append("\\n")
                ch == '\r' -> append("\\r")
                ch == '\t' -> append("\\t")
                ch == '\b' -> append("\\b")
                ch == '\u000c' -> append("\\f")
                ch.code < 0x20 || ch.code > 0x7f -> append("\\u%04x".format(ch.code))
                else -> append(ch)
            }
            append('"')
        }
        fun m(x: Map<String, Int>) = x.entries.joinToString(", ", "{", "}") { "${s(it.key)}: ${it.value}" }
        val fs = r.findings.joinToString(", ", "[", "]") { f ->
            "{\"kind\": ${s(f.kind)}, \"summary\": ${s(f.summary)}, \"details\": ${f.details.joinToString(", ", "[", "]") { s(it) }}, " +
                "\"info\": ${f.info}, \"tie\": ${f.tie}}"
        }
        return "{\"notes_scanned\": ${r.notesScanned}, \"findings_total\": ${r.findingsTotal}, \"findings_blocking\": ${r.findingsBlocking}, " +
            "\"counts\": ${m(r.counts)}, \"info_counts\": ${m(r.infoCounts)}, \"proposed_notes\": ${r.proposedNotes}, " +
            "\"ignored_log_fields\": ${r.ignoredLogFields}, \"skipped_template_titles\": ${r.skippedTemplateTitles}, \"findings\": $fs}"
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val folder = args.getOrNull(0) ?: error("usage: DreamLint <folder> [staleDays]")
        val stale = args.getOrNull(1)?.toInt() ?: 90
        println(toJson(runScan(File(folder).toPath().toAbsolutePath().normalize(), stale)))
    }
}
