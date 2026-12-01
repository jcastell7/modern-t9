# Modern T9 — Developer Documentation

Modern T9 is a nine-key predictive (T9) keyboard for current Android. It has no network
access and no telemetry, and its prediction engine is a replaceable module. These
documents describe how it is put together, how it predicts, and how it is built,
tested and released.

| | |
|---|---|
| **Application ID** | `io.github.jcastell7.modernt9` |
| **Current version** | `1.1.0` (`versionCode 6`) |
| **Licence** | GPL-3.0-or-later. Dictionaries are CC BY-SA 4.0 |
| **Languages** | English (US), Spanish (Latin America), or both at once |
| **Platform** | Android 8.0+ (`minSdk 26`), `targetSdk`/`compileSdk 36` |
| **Stack** | Kotlin 2.0.21, Jetpack Compose (BOM 2024.12.01), AGP 8.7.3, Gradle 9.3.1 |
| **Permissions** | None declared |
| **Tests** | 390 JVM unit tests. No emulator needed |

## Contents

| Document | What it covers |
|---|---|
| [architecture.md](architecture.md) | Modules, the engine seam, the IME service, threading, lifecycle, storage and privacy enforcement |
| [engine.md](engine.md) | The `InputEngine` contract, keypad encoding, and how the built-in `TrieEngine` ranks, learns and persists |
| [keyboard-ui.md](keyboard-ui.md) | Panes, key layout, gestures, typing behaviour (space, shift, punctuation, ABC mode, re-editing) and the settings screen |
| [dictionaries.md](dictionaries.md) | Where the word lists come from, how they are built, the Latin American preference, and licensing |
| [build-and-test.md](build-and-test.md) | Prerequisites, building, the test suite, installing on a device, diagnostics and troubleshooting |
| [release-process.md](release-process.md) | Versioning, changelogs, CI, the tag-driven release workflow, signing, reproducible builds and F-Droid |

Related documents at the repository root:

- [`README.md`](../README.md) is the public, user-facing overview.
- [`PRIVACY.md`](../PRIVACY.md) is the privacy policy: what is stored, what is never
  learned, backup and the emoji font.
- [`LICENSE`](../LICENSE) holds the full GPL-3.0 text.

## Repository map

```
modern-t9/
├── app/                         Android application (IME service, Compose UI, settings)
│   ├── src/main/kotlin/io/github/jcastell7/modernt9/
│   │   ├── T9InputMethodService.kt   the keyboard: editor events → engine → UI
│   │   ├── Engines.kt                engine registry + Android EngineResources
│   │   ├── SettingsActivity.kt       launcher activity / settings
│   │   ├── PhrasesViewModel.kt       "My words" list, export/import
│   │   ├── WordsFile.kt              export/import text format
│   │   ├── EditorFields.kt           inputType/imeOptions → FieldType, incognito
│   │   ├── MultiTap.kt               ABC (prediction-off) letter cycling
│   │   ├── PunctuationCycler.kt      multi-tap punctuation state
│   │   ├── ClipboardHistory.kt       in-memory clipboard history
│   │   ├── DebugLog.kt               opt-in diagnostic log
│   │   ├── Preferences.kt            SharedPreferences wrapper
│   │   ├── AboutSection.kt           in-app licences and attribution
│   │   └── ui/                       Compose panes, keys, gestures, theme
│   ├── src/main/assets/dict/         en.txt, es.txt (80,000 words each)
│   └── src/main/res/                 manifest resources, IME subtypes, backup rules
├── engine-api/                  pure-Kotlin contract: InputEngine, Keypad, Punctuation, model
├── engine-trie/                 pure-Kotlin default engine: TrieEngine, DigitTrie, stores
├── tools/                       dictionary build scripts (corpus is fetched, not committed)
├── fastlane/metadata/android/   store listing (en-US, es): text, changelogs, screenshots
├── images/                      logo source, README image
└── .github/workflows/           ci.yml, release.yml
```

## Known limitations

These are true of the current release and worth stating in release notes:

- Only English (US) and Spanish (Latin America) are available. The settings screen is
  English only, and there is no `values-es/`.
- Screen-reader support is incomplete because key glyphs (`⌫`, `⇧`, `↵`, `⊕`, …) have
  no content descriptions.
- There are no instrumented or UI tests. The IME service and the Compose UI are tested
  by hand only.
- The keyboard has one dark theme and no theme options.
- A saved phrase that begins with a symbol other than `@`, `#` or `+` cannot be reached
  by typing. Ones that begin with those, or with a digit, can.
- The first keyboard open after a process start takes a moment (about 2.5 s on a
  debug build) while both dictionaries load. Keys pressed during that time are queued
  and replayed; backspace works immediately, deleting text or cancelling the last
  queued key.
- Learned use counts are written when a field loses focus. If the process is killed
  mid-session, uses since the last write are lost (saved words and phrases are written
  at once).
- `PunctuationCycler` (multi-tap punctuation on a single key) is implemented and tested
  but not wired to any key. Punctuation is typed from the bottom row, the swipe-downs,
  the left strip and the symbol panes.
- `KeyAction.ToggleGestures` exists but does nothing, and no key sends it.
