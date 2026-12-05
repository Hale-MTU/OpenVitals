# Scripts

Only one thing made here ships in the app: the medicine name lists under
`app/src/main/assets/medicines`. `medicine-catalog/build_national.py` writes the French,
Finnish, Swedish and Estonian registers, and `medicine-catalog/build_ema.py`, run after it, the
EMA's public Article 57 data for every other country. It runs on a developer machine (the app has no network),
its output is committed, and it is run again before a release to refresh the names.
`THIRD_PARTY_NOTICES.md` records the source and its terms.

Nothing else in here ships. The shell scripts at the top level are what
CI and a release run (`ci-*.sh`, `release.sh`, `version-code.sh`, the publish
and announce scripts) and the checks the gate calls (`verify-translations.py`,
`verify-r8-keeps.py`, `generate-translation-coverage.py`, and
`ci-submodule-pointers.sh`, which fails when a submodule points at a commit its
library's default branch does not reach). The fixture builders that
once lived beside them (`tool/`, then here) were removed in 2026-10; the
committed fixtures they produced stay as they are.

## What did NOT move here from the Flutter era

Nothing Dart survives in this repository. `scripts/verify_l10n.dart` and its
checks were superseded by `scripts/verify-translations.py` plus the JVM tests
(`StringFormatSpecifierTest`, `TranslationCatalogTest`).
