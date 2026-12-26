# DreamLint

**Lint your agent's memory before it starts hallucinating its own past.**

Point DreamLint at a folder of markdown memory notes and it reports which
notes are outdated, duplicated, or contradicted by newer ones, then proposes
a smaller, cleaner set. Every finding cites the file and line it came from.

DreamLint **never modifies the scanned folder**. It reports; a human decides.

## Why DreamLint

Agent memory rots: the same fact gets written twice, an old preference sits
next to the new one, and a plan from September still reads as current.
Automatic consolidation, such as Anthropic's "dreaming" for agent memory
(the feature DreamLint is named after) and Claude Code's auto dream, rewrites
memory for you. DreamLint is the other half: a check you can read and trust.

- **Deterministic and offline.** No model calls, no network, same result
  every run. Single file, Python standard library only.
- **Read-only, with evidence.** Each finding names `file:line`, so you can
  judge it in seconds.
- **A gate, not just a report.** Exit codes and `--fail-on` make it a CI or
  pre-commit check for a memory folder kept in git.
- **An audit after consolidation.** Run it after an automatic memory rewrite
  to see what is still duplicated or contradicted.

## Install

```
pipx install git+https://github.com/sagacioussid02/dreamlint
```

Or with no install at all: download `dreamlint.py` and run
`python3 dreamlint.py <folder>`. Python 3.9 or newer.

## Try it

The repo ships a small sample memory folder with problems planted in it:

```
dreamlint examples/memory --stale-days 3650
```

```
DUPLICATES (2)
  exact duplicate paragraph in 2 places: MEMORY.md:16, 2026-11-03.md:7
    keep MEMORY.md:16
    drop copy at 2026-11-03.md:7
  near-duplicate paragraphs (86% similar): deploy-process-v1.md:6 ≈ deploy-process.md:6
    keep deploy-process.md:6

CONTRADICTIONS (2)
  "preferred editor" (preferences) stated with 2 different values
    MEMORY.md:8 (2026-10-01): vim
    2026-11-03.md:5 (2026-11-03): neovim ← wins (newest)
  "status" (project alpha) stated with 2 different values
    MEMORY.md:13 (2026-10-01): in review
    project-alpha.md:6 (2026-11-20): shipped ← wins (newest)
...
Summary: 7 notes → proposed 6 | duplicates 2, contradictions 2, superseded 1 (+1 info), stale 0
```

Project Beta's `Status: blocked` is not flagged against Alpha's: claims are
compared only when they are about the same subject. The full output is in
[`examples/report.txt`](examples/report.txt).

## What it reads

Folders of markdown notes (`*.md`), such as:

- Claude Code memory: a `MEMORY.md` index plus topic files.
- Daily-note folders (`2026-11-03.md`, one file per day).
- Obsidian-style vaults and other one-note-per-topic folders.

Other memory stores (SQLite, vector databases, `.mdc` rules files) aren't read
yet. `node_modules`, `venv`, `dist`, `build` and folders whose name starts
with a dot are skipped, so pointing DreamLint at a repo root works.

## Usage

```
dreamlint <folder> [--stale-days 90] [--format text|json] [--propose] [--out DIR]
                   [--fail-on duplicate,contradiction,superseded,stale|none]
                   [--exclude GLOB ...] [--no-default-ignores]
```

- Default: scan and print the report. Read-only, always.
- `--format json`: machine-readable report, including `findings_blocking`.
- `--propose`: also write `dreamlint-proposal.md`, a per-change action list
  (merge / drop / keep / review) for human approval. Written to the current
  directory, or `--out DIR`. It is never written into the scanned folder
  (DreamLint refuses, exit 2) and it applies nothing.
- `--fail-on`: which checks exit 1, as a comma list (default: all four), or
  `none`. For a CI or pre-commit gate, `--fail-on duplicate,contradiction`
  is a good start.
- `--exclude GLOB`: skip paths matching a glob relative to the folder
  (repeatable), e.g. `--exclude 'archive/**'`. Patterns listed one per line
  in `<folder>/.dreamlintignore` are added too.
- `--no-default-ignores`: also scan `node_modules`, `venv`, dot-folders and
  the like.
- Exit codes: `0` nothing actionable · `1` actionable findings · `2` usage or
  scan error. Informational findings (historical markers) never exit 1.

## The four checks

1. **Duplicates**: exact duplicate paragraphs (identical normalized text in
   2+ places) and near-duplicates (paragraph token-set Jaccard ≥ 0.85).
   Each group names a keeper: a curated priority file (`MEMORY.md`) first,
   else the newest copy.
2. **Structured contradictions**: claims extracted from bullet lines
   (`key: value`, `key — value`, `**Key:** value`). Each claim is scoped to
   its subject: a topic note's title (`# Project Alpha`), or, in a daily
   note (date in the filename) or `MEMORY.md`, the `##` section it sits
   under (claims under the H1 alone are global). The same key about the
   same subject with different values in different notes is flagged. The
   newest-dated note wins and both citations are shown; when the newest
   values share a date, it is reported as a tie to review, not a winner.
   Labels reused as log fields (opaque ID values, narrative-length values,
   or more than 5 distinct values) are ignored as records rather than
   facts, and counted openly in the report.
3. **Superseded**: a note whose title is covered again by a strictly newer
   note that restates it (at least half its text in common, or one of its
   claims given a new value), citing the newer one. A shared heading alone
   is not enough, and titles used by more than 3 notes (`# Daily log`,
   `# Notes`) are treated as templates, skipped, and counted in the report.
   Lines carrying explicit historical markers (`SUPERSEDED`, `no longer`,
   `moved to`, `replaced by`) are reported as informational, never as
   errors.
4. **Stale**: notes older than `--stale-days` (default 90) that no newer
   note references or updates. The lowest-severity check: a review prompt,
   not a verdict.

Note dates are resolved as: frontmatter `date:` → date in the filename →
first in-text date → file modification time.

## Limits (stated in every report)

- Deterministic checks only. **Semantic contradictions are not checked**:
  two notes can say the same fact in different words and DreamLint will not
  connect them.
- Markdown folders only; other memory stores need adapters.
- On log-style folders (daily journals with templated field labels), expect
  a few residual log-field flags among the real findings. Every flag carries
  file and line evidence, so it's quick to judge.

## Use in CI

```yaml
- run: pipx install git+https://github.com/sagacioussid02/dreamlint
- run: dreamlint memory/ --fail-on duplicate,contradiction
```

## Development

```
python3 -m unittest discover -s tests
```

The suite covers each check, subject scoping, shared-heading and template
cases, scan scope and ignore rules, exit codes and `--fail-on`, JSON output,
that `examples/report.txt` is current, and the read-only guarantee (scanned
files unchanged after a `--propose` run; proposal refused inside the scanned
folder). See [CONTRIBUTING.md](CONTRIBUTING.md) and
[CHANGELOG.md](CHANGELOG.md).

## License

MIT. See [LICENSE](LICENSE).
