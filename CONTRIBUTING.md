# Contributing to DreamLint

Thanks for helping. A few ground rules keep the tool small and trustworthy:

- **Stdlib only, single file.** `dreamlint.py` has no dependencies and runs
  offline. Keep it that way.
- **Read-only.** DreamLint never writes into the folder it scans.
- **Evidence for every finding.** A finding must cite `file:line`.
- **Tests with every change.** Add a case to `tests/test_dreamlint.py` that
  fails before your fix and passes after. Run:

  ```
  python3 -m unittest discover -s tests
  ```

  If you change what the sample report prints, regenerate it:

  ```
  python3 dreamlint.py examples/memory --stale-days 3650 > examples/report.txt
  ```

- **Fixtures are made up.** Never commit a real memory folder or a report
  built from one, in tests, examples or issues.

Add a line under "Unreleased" in `CHANGELOG.md` for anything a user would
notice.
