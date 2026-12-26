"""DreamLint tests — stdlib unittest only.

Fixture corpora are built in temp directories: planted duplicates,
contradictions, supersede chains, stale notes, and a clean corpus that
must yield zero findings. Also covers exit codes and the read-only
guarantee (scanned files are never modified, proposal never lands in
the scanned folder).
"""

import hashlib
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import dreamlint  # noqa: E402

SCRIPT = Path(__file__).resolve().parent.parent / "dreamlint.py"


def write(root: Path, name: str, text: str) -> Path:
    p = root / name
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")
    return p


def scan(root: Path, stale_days: int = 90) -> dict:
    return dreamlint.run_scan(root, stale_days)


def kinds(result: dict) -> list:
    return [f["kind"] for f in result["findings"]]


class CorpusTestCase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name) / "notes"
        self.root.mkdir()

    def tearDown(self):
        self.tmp.cleanup()


class TestDuplicates(CorpusTestCase):
    def test_exact_duplicate_across_files(self):
        write(self.root, "2026-10-01.md",
              "# Day one\n\nThe user prefers tea over coffee in the morning always.\n")
        write(self.root, "2026-10-02.md",
              "# Day two\n\nThe user prefers tea over coffee in the morning always.\n")
        r = scan(self.root)
        dups = [f for f in r["findings"] if f["kind"] == "duplicate"]
        self.assertEqual(len(dups), 1)
        self.assertIn("exact duplicate", dups[0]["summary"])

    def test_exact_duplicate_within_one_file(self):
        write(self.root, "a.md",
              "# A\n\nRepeated fact about the project deadline being Friday.\n\n"
              "Repeated fact about the project deadline being Friday.\n")
        r = scan(self.root)
        self.assertIn("duplicate", kinds(r))

    def test_near_duplicate_above_threshold(self):
        write(self.root, "a.md",
              "# A\n\nThe assistant should always confirm before sending any email message.\n")
        write(self.root, "b.md",
              "# B\n\nThe assistant should always confirm before sending any email.\n")
        r = scan(self.root)
        dups = [f for f in r["findings"] if f["kind"] == "duplicate"]
        self.assertTrue(any("near-duplicate" in f["summary"] for f in dups))

    def test_similar_topic_but_different_text_not_flagged(self):
        write(self.root, "a.md",
              "# A\n\nCats are small domestic animals that sleep most of the day.\n")
        write(self.root, "b.md",
              "# B\n\nDogs need daily walks and enjoy playing fetch in the park.\n")
        r = scan(self.root)
        self.assertNotIn("duplicate", kinds(r))

    def test_short_paragraphs_ignored(self):
        write(self.root, "a.md", "# A\n\nSee above.\n")
        write(self.root, "b.md", "# B\n\nSee above.\n")
        r = scan(self.root)
        self.assertNotIn("duplicate", kinds(r))

    def test_keeper_prefers_priority_file(self):
        write(self.root, "2026-10-01.md",
              "# Old\n\nThe user prefers tea over coffee in the morning always.\n")
        write(self.root, "MEMORY.md",
              "# Memory\n\nThe user prefers tea over coffee in the morning always.\n")
        r = scan(self.root)
        dups = [f for f in r["findings"] if f["kind"] == "duplicate"]
        self.assertTrue(any("keep MEMORY.md" in d for d in dups[0]["details"]))


class TestContradictions(CorpusTestCase):
    def test_key_value_contradiction_newer_wins(self):
        write(self.root, "2026-10-01.md", "# A\n\n- Preferred editor: vim\n")
        write(self.root, "2026-11-01.md", "# B\n\n- Preferred editor: emacs\n")
        r = scan(self.root)
        cons = [f for f in r["findings"] if f["kind"] == "contradiction"]
        self.assertEqual(len(cons), 1)
        joined = " ".join(cons[0]["details"])
        self.assertIn("vim", joined)
        self.assertIn("emacs", joined)
        winner_line = [d for d in cons[0]["details"] if "wins" in d]
        self.assertEqual(len(winner_line), 1)
        self.assertIn("2026-11-01.md", winner_line[0])

    def test_same_value_is_not_a_contradiction(self):
        write(self.root, "2026-10-01.md", "# A\n\n- Preferred editor: vim\n")
        write(self.root, "2026-11-01.md", "# B\n\n- Preferred editor: vim\n")
        r = scan(self.root)
        self.assertNotIn("contradiction", kinds(r))

    def test_bolded_lead_claim(self):
        write(self.root, "2026-10-01.md", "# A\n\n- **Deploy target:** Vercel\n")
        write(self.root, "2026-11-01.md", "# B\n\n- **Deploy target:** Netlify\n")
        r = scan(self.root)
        self.assertIn("contradiction", kinds(r))

    def test_em_dash_claim(self):
        write(self.root, "2026-10-01.md", "# A\n\n- Home city — Denver\n")
        write(self.root, "2026-11-01.md", "# B\n\n- Home city — Orem\n")
        r = scan(self.root)
        self.assertIn("contradiction", kinds(r))

    def test_id_valued_log_field_not_a_contradiction(self):
        write(self.root, "2026-10-01.md",
              "# A\n\n- Claim: 587562dbdf2a408ed6e40ed7805d946d\n")
        write(self.root, "2026-11-01.md",
              "# B\n\n- Claim: 3d905a23d29b60a7e1760a8b116cedcb\n")
        r = scan(self.root)
        self.assertNotIn("contradiction", kinds(r))

    def test_high_cardinality_field_ignored_openly(self):
        for i in range(7):
            write(self.root, f"2026-10-0{i + 1}.md",
                  f"# D{i}\n\n- Topic: subject number {i} here\n")
        r = scan(self.root)
        self.assertNotIn("contradiction", kinds(r))
        self.assertEqual(r["ignored_log_fields"], 1)

    def test_narrative_value_not_a_fact_claim(self):
        long_a = "a very long narrative sentence " * 6
        long_b = "an entirely different narrative " * 6
        write(self.root, "2026-10-01.md", f"# A\n\n- Note: {long_a}\n")
        write(self.root, "2026-11-01.md", f"# B\n\n- Note: {long_b}\n")
        r = scan(self.root)
        self.assertNotIn("contradiction", kinds(r))

    def test_contradiction_within_one_file_not_flagged(self):
        write(self.root, "a.md",
              "# A\n\n- Preferred editor: vim\n\n- Preferred editor: emacs\n")
        r = scan(self.root)
        self.assertNotIn("contradiction", kinds(r))


class TestContradictionScoping(CorpusTestCase):
    """Issue #1: claims are compared only within the same subject."""

    def test_generic_keys_in_unrelated_project_notes_not_flagged(self):
        write(self.root, "alpha.md", "# Project Alpha\n\n- Status: done\n- Owner: Priya\n")
        write(self.root, "beta.md", "# Project Beta\n\n- Status: blocked\n- Owner: Dev\n")
        r = scan(self.root)
        self.assertNotIn("contradiction", kinds(r))

    def test_same_subject_in_two_notes_still_flagged(self):
        write(self.root, "alpha.md", "# Project Alpha\n\n- Status: done\n")
        write(self.root, "alpha-update.md", "# Project Alpha\n\n- Status: blocked\n")
        r = scan(self.root)
        cons = [f for f in r["findings"] if f["kind"] == "contradiction"]
        self.assertEqual(len(cons), 1)
        self.assertIn("project alpha", cons[0]["summary"])

    def test_memory_section_matches_topic_note_title(self):
        write(self.root, "MEMORY.md",
              "# Memory\n\n## Alpha\n\n- Status: done\n\n## Beta\n\n- Status: blocked\n")
        write(self.root, "alpha.md", "# Alpha\n\n- Status: paused\n")
        r = scan(self.root)
        cons = [f for f in r["findings"] if f["kind"] == "contradiction"]
        self.assertEqual(len(cons), 1)
        self.assertIn("alpha", cons[0]["summary"])
        joined = " ".join(cons[0]["details"])
        self.assertIn("paused", joined)
        self.assertNotIn("blocked", joined)

    def test_journal_sections_scope_claims(self):
        write(self.root, "2026-10-01.md", "# Daily log\n\n## Alpha\n\n- Status: done\n")
        write(self.root, "2026-10-02.md", "# Daily log\n\n## Beta\n\n- Status: blocked\n")
        r = scan(self.root)
        self.assertNotIn("contradiction", kinds(r))

    def test_same_date_contradiction_is_a_tie(self):
        write(self.root, "a.md", "# Editor\n\n- Preferred: vim\n")
        write(self.root, "b.md", "# Editor\n\n- Preferred: emacs\n")
        r = scan(self.root)  # no dates: both fall back to today's mtime
        cons = [f for f in r["findings"] if f["kind"] == "contradiction"]
        self.assertEqual(len(cons), 1)
        self.assertTrue(cons[0]["tie"])
        joined = " ".join(cons[0]["details"])
        self.assertIn("tie, review", joined)
        self.assertNotIn("wins", joined)
        proposal = dreamlint.build_proposal(r["_notes"], r["_findings"], r["proposed_notes"])
        self.assertIn("REVIEW (same date", proposal)
        self.assertNotIn("DROP older claim", proposal)


class TestSuperseded(CorpusTestCase):
    def test_same_title_newer_note_supersedes(self):
        write(self.root, "2026-10-01.md", "# Project status\n\nOld status text here.\n")
        write(self.root, "2026-11-01.md", "# Project status\n\nNew status text here.\n")
        r = scan(self.root)
        sup = [f for f in r["findings"] if f["kind"] == "superseded" and not f["info"]]
        self.assertEqual(len(sup), 1)
        self.assertIn("2026-10-01.md", sup[0]["summary"])
        self.assertIn("2026-11-01.md", sup[0]["details"][0])

    def test_supersede_chain_flags_all_but_newest(self):
        write(self.root, "2026-09-01.md", "# Plan\n\nVersion one of the plan text.\n")
        write(self.root, "2026-10-01.md", "# Plan\n\nVersion two of the plan text.\n")
        write(self.root, "2026-11-01.md", "# Plan\n\nVersion three of the plan text.\n")
        r = scan(self.root)
        sup = [f for f in r["findings"] if f["kind"] == "superseded" and not f["info"]]
        self.assertEqual(len(sup), 2)

    def test_explicit_marker_is_informational(self):
        write(self.root, "a.md",
              "# A\n\n- Old address: 1 Main St — SUPERSEDED by the move in June.\n")
        r = scan(self.root)
        sup = [f for f in r["findings"] if f["kind"] == "superseded"]
        self.assertTrue(sup)
        self.assertTrue(all(f["info"] for f in sup))

    def test_different_titles_not_superseded(self):
        write(self.root, "2026-10-01.md", "# Apples\n\nText about apples here now.\n")
        write(self.root, "2026-11-01.md", "# Oranges\n\nText about oranges here now.\n")
        r = scan(self.root)
        sup = [f for f in r["findings"] if f["kind"] == "superseded" and not f["info"]]
        self.assertEqual(sup, [])


class TestSupersededNeedsSharedContent(CorpusTestCase):
    """Issue #2: a shared heading alone does not make a note superseded."""

    def test_daily_notes_sharing_a_heading_not_superseded(self):
        write(self.root, "2026-10-01.md",
              "# Daily log\n\nWorked on alpha today with lots of detail here.\n")
        write(self.root, "2026-10-02.md",
              "# Daily log\n\nWorked on beta today, different stuff entirely here.\n")
        r = scan(self.root)
        sup = [f for f in r["findings"] if f["kind"] == "superseded" and not f["info"]]
        self.assertEqual(sup, [])
        self.assertEqual(r["proposed_notes"], 2)

    def test_restated_and_changed_process_is_superseded(self):
        write(self.root, "deploy-2026-09.md",
              "---\ndate: 2026-09-01\n---\n# Deploy process\n\n"
              "Run the tests, build the image, push it to the registry, "
              "then deploy to staging and promote to production by hand.\n")
        write(self.root, "deploy-2026-11.md",
              "---\ndate: 2026-11-01\n---\n# Deploy process\n\n"
              "Run the tests, build the image, push it to the registry, "
              "then deploy to staging and promote to production automatically.\n")
        r = scan(self.root)
        sup = [f for f in r["findings"] if f["kind"] == "superseded" and not f["info"]]
        self.assertEqual(len(sup), 1)
        self.assertIn("deploy-2026-09.md", sup[0]["summary"])

    def test_topic_note_with_changed_claim_is_superseded(self):
        write(self.root, "home-v1.md",
              "---\ndate: 2026-01-01\n---\n# Home\n\n- City: Denver\n")
        write(self.root, "home-v2.md",
              "---\ndate: 2026-06-01\n---\n# Home\n\nWe moved this spring.\n\n- City: Provo\n")
        r = scan(self.root)
        sup = [f for f in r["findings"] if f["kind"] == "superseded" and not f["info"]]
        self.assertEqual(len(sup), 1)

    def test_template_titles_skipped_and_counted(self):
        for i in range(5):
            write(self.root, f"2026-10-0{i + 1}.md",
                  "# Daily log\n\n## Mood\n\nFine today overall, nothing much to add.\n")
        r = scan(self.root)
        sup = [f for f in r["findings"] if f["kind"] == "superseded" and not f["info"]]
        self.assertEqual(sup, [])
        self.assertEqual(r["skipped_template_titles"], 1)


class TestStale(CorpusTestCase):
    def test_stale_note_flagged(self):
        write(self.root, "2020-01-15.md", "# Ancient\n\nThis fact was written long ago.\n")
        write(self.root, "2020-01-16.md", "# Other\n\nUnrelated newer-ish content.\n")
        r = scan(self.root, stale_days=90)
        self.assertIn("stale", kinds(r))

    def test_recent_note_not_stale(self):
        import datetime
        today = datetime.date.today().isoformat()
        write(self.root, f"{today}.md", "# Fresh\n\nWritten today, definitely fresh.\n")
        r = scan(self.root, stale_days=90)
        self.assertNotIn("stale", kinds(r))

    def test_large_threshold_suppresses_stale(self):
        write(self.root, "2020-01-15.md", "# Ancient\n\nThis fact was written long ago.\n")
        r = scan(self.root, stale_days=100000)
        self.assertNotIn("stale", kinds(r))

    def test_referenced_old_note_not_stale(self):
        write(self.root, "2020-01-15.md", "# Ancient\n\nThis fact was written long ago.\n")
        write(self.root, "2020-06-15.md",
              "# Followup\n\nAs noted in 2020-01-15.md, that fact still stands.\n")
        r = scan(self.root, stale_days=90)
        stale = [f for f in r["findings"] if f["kind"] == "stale"
                 and "2020-01-15" in f["summary"]]
        self.assertEqual(stale, [])


class TestCleanCorpus(CorpusTestCase):
    def test_clean_corpus_zero_findings(self):
        import datetime
        base = datetime.date.today()
        d1 = (base - datetime.timedelta(days=2)).isoformat()
        d2 = (base - datetime.timedelta(days=1)).isoformat()
        write(self.root, f"{d1}.md",
              "# Garden\n\nThe tomatoes were planted in the raised bed this spring.\n\n"
              "- Watering day: Saturday\n")
        write(self.root, f"{d2}.md",
              "# Travel\n\nThe train to the coast leaves from the central station.\n\n"
              "- Watering day: Saturday\n")
        r = scan(self.root)
        self.assertEqual(r["findings_total"], 0)


class TestProposal(CorpusTestCase):
    def test_note_with_its_own_claim_not_counted_removable(self):
        write(self.root, "MEMORY.md",
              "# Memory\n\nThe assistant should always confirm before sending email.\n")
        write(self.root, "2026-11-03.md",
              "# Daily log\n\n- Editor: neovim\n\n"
              "The assistant should always confirm before sending email.\n")
        r = scan(self.root)
        self.assertEqual(r["proposed_notes"], 2)


class TestExample(unittest.TestCase):
    def test_example_report_is_current(self):
        repo = Path(__file__).resolve().parent.parent
        proc = subprocess.run(
            [sys.executable, str(SCRIPT), "examples/memory", "--stale-days", "3650"],
            capture_output=True, text=True, cwd=repo)
        expected = (repo / "examples" / "report.txt").read_text(encoding="utf-8")
        self.assertEqual(proc.stdout, expected)


class TestScanScope(CorpusTestCase):
    """Issue #5: what gets scanned."""

    def test_node_modules_and_dot_folders_skipped(self):
        write(self.root, "CLAUDE.md", "# Project\n\nProject memory lives here.\n")
        write(self.root, "node_modules/pkg/README.md", "# pkg\n\nA dependency readme.\n")
        write(self.root, ".venv/lib/README.md", "# venv\n\nA virtualenv readme.\n")
        write(self.root, "build/notes.md", "# build\n\nBuild output.\n")
        r = scan(self.root)
        self.assertEqual([n.rel for n in r["_notes"]], ["CLAUDE.md"])

    def test_no_default_ignores_scans_everything(self):
        write(self.root, "a.md", "# A\n\nTop level note.\n")
        write(self.root, "node_modules/pkg/README.md", "# pkg\n\nA dependency readme.\n")
        r = dreamlint.run_scan(self.root, 90, default_ignores=False)
        self.assertEqual(r["notes_scanned"], 2)

    def test_exclude_glob(self):
        write(self.root, "a.md", "# A\n\nKeep this note.\n")
        write(self.root, "archive/old.md", "# Old\n\nArchived note.\n")
        write(self.root, "archive/deeper/older.md", "# Older\n\nDeeper archived note.\n")
        for pattern in ("archive/**", "archive/", "archive"):
            r = dreamlint.run_scan(self.root, 90, exclude=(pattern,))
            self.assertEqual([n.rel for n in r["_notes"]], ["a.md"], pattern)

    def test_dreamlintignore_file(self):
        write(self.root, "a.md", "# A\n\nKeep this note.\n")
        write(self.root, "drafts/x.md", "# X\n\nA draft.\n")
        write(self.root, ".dreamlintignore", "# drafts are not memory\ndrafts/\n")
        r = scan(self.root)
        self.assertEqual([n.rel for n in r["_notes"]], ["a.md"])


class TestNearDuplicatePairs(unittest.TestCase):
    """Issue #5: the indexed search finds exactly what a full scan finds."""

    def test_matches_brute_force(self):
        import random
        rng = random.Random(7)
        words = [f"w{i}" for i in range(60)]
        sets = []
        for _ in range(250):
            if sets and rng.random() < 0.3:
                base = list(rng.choice(sets))
                base[rng.randrange(len(base))] = rng.choice(words)
                sets.append(frozenset(base + rng.sample(words, rng.randint(0, 1))))
            else:
                sets.append(frozenset(rng.sample(words, rng.randint(4, 14))))
        pool = [type("P", (), {"tokens": t})() for t in sets]
        brute = [(i, j) for i in range(len(sets)) for j in range(i + 1, len(sets))
                 if len(sets[i] & sets[j]) / len(sets[i] | sets[j]) >= 0.85]
        self.assertTrue(brute)
        self.assertEqual(dreamlint.near_duplicate_pairs(pool, 0.85), brute)


class TestCli(unittest.TestCase):
    def run_cli(self, *argv, cwd=None):
        return subprocess.run([sys.executable, str(SCRIPT), *argv],
                              capture_output=True, text=True, cwd=cwd)

    def test_exit_0_clean(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "notes"
            root.mkdir()
            import datetime
            today = datetime.date.today().isoformat()
            write(root, f"{today}.md", "# Fresh\n\nA single fresh note with unique text.\n")
            proc = self.run_cli(str(root))
            self.assertEqual(proc.returncode, 0, proc.stderr)

    def test_exit_1_findings(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "notes"
            root.mkdir()
            write(root, "a.md", "# A\n\nThe user prefers tea over coffee in the morning always.\n")
            write(root, "b.md", "# B\n\nThe user prefers tea over coffee in the morning always.\n")
            proc = self.run_cli(str(root))
            self.assertEqual(proc.returncode, 1)

    def test_exit_0_when_only_informational(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "notes"
            root.mkdir()
            import datetime
            today = datetime.date.today().isoformat()
            write(root, f"{today}.md", "# Home\n\nWe moved to Denver last year and love it here.\n")
            proc = self.run_cli(str(root))
            self.assertEqual(proc.returncode, 0, proc.stdout)
            self.assertIn("superseded 0 (+1 info)", proc.stdout)
            proc = self.run_cli(str(root), "--format", "json")
            data = json.loads(proc.stdout)
            self.assertEqual(data["findings_blocking"], 0)
            self.assertEqual(data["info_counts"]["superseded"], 1)

    def test_fail_on_limits_which_checks_exit_1(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "notes"
            root.mkdir()
            write(root, "a.md", "# A\n\nThe user prefers tea over coffee in the morning always.\n")
            write(root, "b.md", "# B\n\nThe user prefers tea over coffee in the morning always.\n")
            self.assertEqual(self.run_cli(str(root), "--fail-on", "contradiction").returncode, 0)
            self.assertEqual(self.run_cli(str(root), "--fail-on", "duplicate").returncode, 1)
            self.assertEqual(self.run_cli(str(root), "--fail-on", "none").returncode, 0)
            self.assertEqual(self.run_cli(str(root), "--fail-on", "typo").returncode, 2)

    def test_section_headers_spelled_correctly(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "notes"
            root.mkdir()
            write(root, "a.md", "# A\n\n- Old address: 1 Main St, no longer used.\n")
            proc = self.run_cli(str(root))
            self.assertIn("SUPERSEDED (1)", proc.stdout)
            self.assertNotIn("SUPERSEDEDS", proc.stdout)

    def test_exclude_flag_on_cli(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "notes"
            root.mkdir()
            write(root, "a.md", "# A\n\nThe user prefers tea over coffee in the morning always.\n")
            write(root, "old/b.md", "# B\n\nThe user prefers tea over coffee in the morning always.\n")
            self.assertEqual(self.run_cli(str(root)).returncode, 1)
            self.assertEqual(self.run_cli(str(root), "--exclude", "old/**").returncode, 0)

    def test_exit_2_missing_folder(self):
        proc = self.run_cli("/nonexistent/folder/xyz")
        self.assertEqual(proc.returncode, 2)

    def test_report_header_states_coverage_limit(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "notes"
            root.mkdir()
            write(root, "a.md", "# A\n\nA single note with some unique text in it.\n")
            proc = self.run_cli(str(root))
            self.assertIn("Semantic contradictions are not checked in v1", proc.stdout)

    def test_json_format(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "notes"
            root.mkdir()
            write(root, "a.md", "# A\n\nThe user prefers tea over coffee in the morning always.\n")
            write(root, "b.md", "# B\n\nThe user prefers tea over coffee in the morning always.\n")
            proc = self.run_cli(str(root), "--format", "json")
            self.assertEqual(proc.returncode, 1)
            data = json.loads(proc.stdout)
            self.assertEqual(data["notes_scanned"], 2)
            self.assertEqual(data["counts"]["duplicate"], 1)

    def test_readonly_and_propose_goes_to_out_dir(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "notes"
            root.mkdir()
            write(root, "a.md", "# A\n\nThe user prefers tea over coffee in the morning always.\n")
            write(root, "b.md", "# B\n\nThe user prefers tea over coffee in the morning always.\n")

            def hashes():
                return {p.name: hashlib.sha256(p.read_bytes()).hexdigest()
                        for p in root.glob("*.md")}

            before = hashes()
            out_dir = Path(td) / "out"
            proc = self.run_cli(str(root), "--propose", "--out", str(out_dir))
            self.assertEqual(proc.returncode, 1)
            self.assertEqual(hashes(), before)                      # untouched
            self.assertTrue((out_dir / "dreamlint-proposal.md").exists())
            self.assertFalse((root / "dreamlint-proposal.md").exists())

    def test_propose_inside_scanned_folder_refused(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "notes"
            root.mkdir()
            write(root, "a.md", "# A\n\nSome note text that is reasonably unique here.\n")
            proc = self.run_cli(str(root), "--propose", "--out", str(root))
            self.assertEqual(proc.returncode, 2)
            self.assertFalse((root / "dreamlint-proposal.md").exists())


if __name__ == "__main__":
    unittest.main()
