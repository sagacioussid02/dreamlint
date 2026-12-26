# DreamLint for JetBrains IDEs

DreamLint inside IntelliJ IDEA, PyCharm, WebStorm and the other JetBrains IDEs: the same checks as the CLI, highlighted on the lines they cite, with a tool window that lists every finding and jumps to it. No Python needed.

```
jetbrains/
  core/     the checks, ported from dreamlint.py to Kotlin (no IntelliJ dependency)
  plugin/   the IDE plugin: tool window, inline highlights, settings, license check
```

## How it works

- **Same results as the CLI.** `core/` is a line-by-line port of `dreamlint.py`. `ParityTest` runs both on the example folder, the fixture corpora and five random corpora, and compares the JSON: counts, findings, strings and order must match exactly. Change a rule in `dreamlint.py`, change it in `DreamLint.kt` too, and the test tells you if they drift.
- **Memory folder.** Settings › Tools › DreamLint. Blank means auto-detect: the project root, `memory/`, `.claude/memory/` or `notes/`, whichever holds a `MEMORY.md` first. Absolute paths work too, for example Claude Code's per-project memory under `~/.claude/projects/`.
- **Read-only.** Like the CLI, the plugin never edits a note. It highlights and navigates; you decide.

## Free and Pro

| | Free | Pro |
| --- | --- | --- |
| Exact duplicate paragraphs | ✓ | ✓ |
| Stale notes | ✓ | ✓ |
| Historical markers (info) | ✓ | ✓ |
| Near-duplicate paragraphs | count only | ✓ |
| Contradicting facts, newest value marked | count only | ✓ |
| Superseded notes | count only | ✓ |

Free users see how many Pro findings exist and an **Unlock Pro** button that opens the JetBrains license dialog. The license check is JetBrains' own sample code (`license/CheckLicense.java`), as the Marketplace asks.

The CLI stays MIT and free, with all four checks. Pro pays for the IDE side: findings on the exact lines while you edit, live updates on save, and one click to the newer note.

## Proposed prices (not live)

JetBrains Marketplace asks for monthly and yearly prices, for individuals and organizations, and gives every paid plugin a free trial.

| | Monthly | Yearly |
| --- | --- | --- |
| Individual | $3 | $30 |
| Organization | $6 | $60 |

Why: it's a narrow tool for people who keep agent memory in git, so a low price that's easy to expense. JetBrains keeps 15% and handles tax and licensing.

## Build and try

```
gradle -p jetbrains/core test                 # parity with dreamlint.py (needs python3)
gradle -p jetbrains/plugin buildPlugin        # → jetbrains/plugin/build/distributions/*.zip
gradle -p jetbrains/plugin runIde             # a sandbox IDE with the plugin loaded
```

CI (`.github/workflows/jetbrains.yml`) runs the parity tests, builds the plugin, checks its structure and uploads the zip as an artifact. To try a build: Settings › Plugins › ⚙ › Install Plugin from Disk, pick the zip, then open a project with a memory folder.

## Publishing steps (Sidd)

1. Merge the PR and download the plugin zip from the CI run. Try it in your IDE on a real memory folder.
2. Sign in to JetBrains Marketplace and accept the developer agreement (yours to do).
3. Ask JetBrains to make DreamLint a paid (freemium) plugin. They confirm the product code; if it isn't `PDREAMLINT`, change it in `plugin.xml` and `CheckLicense.java`.
4. Set `release-date` and `release-version` in `plugin.xml` for the release, upload the zip, set the prices, and submit for review.
5. Add a "JetBrains plugin" line to the main README once it's approved.

## Listing copy (draft)

**Name:** DreamLint

**Tagline:** Lint your AI agent's memory before it starts hallucinating its own past.

**Description:** Agent memory rots: the same fact written twice, an old preference next to the new one, a plan from September that still reads as current. DreamLint checks a folder of Markdown memory notes (Claude Code memory, daily notes, Obsidian-style vaults) and highlights duplicated, contradicted, superseded and stale notes on the exact lines, with the newest value marked. Deterministic and offline: no model calls, no network, nothing leaves your machine. Read-only: it never edits a note.

**Tags:** AI, agents, memory, Markdown, linter, Claude Code.
