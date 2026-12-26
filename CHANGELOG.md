# Changelog

Releases are numbered for package tools and named after Indian cities in
alphabetical order. Patch releases keep their city.

## Unreleased

### Fixed
- Contradictions are compared per subject, so a generic key like `Status`
  in two different project notes is no longer flagged. Same-date conflicts
  are reported as a tie to review instead of picking a winner. (#1)
- A note is superseded only when a newer same-titled note restates it;
  a shared heading like `# Daily log` is no longer enough. Titles used by
  more than 3 notes are skipped as templates. (#2)
- Informational findings no longer exit 1; section headers spelled
  correctly. (#3)
- A note that states its own fact is no longer counted as removable just
  because its prose is duplicated elsewhere.

### Added
- `--fail-on` to choose which checks exit 1. (#3)
- `--exclude`, `.dreamlintignore` and `--no-default-ignores`;
  `node_modules`, `venv`, `dist`, `build` and dot-folders are skipped by
  default. (#5)
- `examples/memory` sample folder, CI on Python 3.10 and 3.13, contributing
  guide and bug-report template. (#4)
- `jetbrains/`: DreamLint as a JetBrains IDE plugin (tool window, inline
  highlights, settings), with the checks ported to Kotlin and kept in step
  with `dreamlint.py` by parity tests. Freemium: near-duplicates,
  contradictions and superseded notes are Pro.

### Changed
- Near-duplicate search is indexed instead of comparing every pair:
  a 4,000-paragraph folder went from about 15 seconds to under 1, with the
  same findings. (#5)
- JSON `counts` exclude informational findings, which are in `info_counts`.

## 0.1.0 Agra (2026-11-12)

First release: duplicates, structured contradictions, superseded and stale
checks; text and JSON reports; `--propose` action list.
