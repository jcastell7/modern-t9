# Architecture

The design has one main rule: **the prediction engine is replaceable.** The keyboard
turns Android editor events into engine calls and draws whatever the engine returns.
It contains no prediction logic of its own.

```
┌───────────────────────────────────────────────────────────┐
│ :app                                                      │
│                                                           │
│   KeyboardScreen (Compose, stateless)                     │
│        │  KeyAction                ▲  Composition,        │
│        ▼                           │  candidates, state   │
│   T9InputMethodService  ── InputConnection ──► editor     │
│        │                                                  │
│   Engines (registry, process cache, fallback)             │
│        │  EngineResources (assets, data dir, locale)      │
└────────┼──────────────────────────────────────────────────┘
         │  knows nothing about how prediction works
         ▼
┌───────────────────────────────────────────────────────────┐
│ :engine-api    interface InputEngine      ← THE SEAM      │
│ pure Kotlin, no Android imports                           │
│ Keypad · Punctuation · Composition · Candidate · …        │
└────────┬──────────────────────────────────────────────────┘
         │
         ▼
┌───────────────────────────────────────────────────────────┐
│ :engine-trie   TrieEngine (the default and only engine)   │
│ DigitTrie per language · LearnedStore · PhraseStore       │
└───────────────────────────────────────────────────────────┘
```

## Modules

| Module | Kind | Depends on | Role |
|---|---|---|---|
| `:engine-api` | Kotlin/JVM | — | The engine contract and keyboard-level constants: E.161 keypad, accent folding, punctuation sets, data model |
| `:engine-trie` | Kotlin/JVM | `:engine-api` (as `api`) | The built-in engine |
| `:app` | Android application | both | The IME service, Compose UI, settings, registry |

### Why the engine modules have no Android dependency

This is a deliberate constraint:

- **Engines unit-test on the plain JVM.** The engine suites (about 275 tests) run in
  seconds with no emulator and no Robolectric.
- **An engine can run outside a phone.** `EngineResources` (an asset opener, a writable
  directory and a language tag) is the only thing an engine may assume about its host.
  Implement it over the filesystem and the same engine code runs in a desktop harness
  or a test.

Both engine modules target Java 17 bytecode through `jvmTarget` and
`source/targetCompatibility`. They do not use `jvmToolchain(17)`, which would require a
JDK 17 *installation* and fail on build machines that have another JDK and no toolchain
provisioning. See [build-and-test.md](build-and-test.md).

## The engine seam

`InputEngine` (in `engine-api/.../InputEngine.kt`) is the boundary. The app talks to the
engine only through this interface, `UserDictionary` and `EngineFactory`. The
[engine document](engine.md) covers the contract in detail. In outline:

```
initialize()                       once, off the main thread
startSession(EditorContext)        each time a field gains focus
  onDigit / onBackspace / lockLetter / onSymbolKey / resumeEditing  → Composition
  selectCandidate(i) / commitInline()                               → committed text
  learn(text) / predictNextWord()
endSession()                       field loses focus; flush
close()                            flush
```

Every input call returns a `Composition`: the pending digits, the text to show inline,
the ranked candidates and the caret position inside the word. The service renders
exactly that.

### The registry: `Engines.kt`

`Engines` is the only place in the app that names a concrete engine:

```kotlin
val factories: List<EngineFactory> = listOf(
    TrieEngineFactory(),
)
```

- `Engines.create(context, id)` finds the factory by id (falling back to the first),
  builds the engine with an `AndroidEngineResources`, and calls `initialize()`.
- **Fallback.** If `create`/`initialize` throws, the failure is logged and the default
  engine is built instead. An unfinished backend can never leave the user without a
  keyboard.
- **Process cache.** The built engine is cached per process, keyed by id. Parsing
  160,000 dictionary words takes a noticeable moment, and Android can destroy and
  recreate the IME service while the process stays alive. The cache means that cost is
  paid once per process. `Engines.invalidate()` drops it.
- The settings screen lists `factories` automatically, so a new engine shows up in the
  engine picker without UI changes.

`AndroidEngineResources` maps the abstraction onto Android:

| `EngineResources` | Android implementation |
|---|---|
| `openAsset("dict/en.txt")` | `context.assets.open(...)`, null on failure |
| `dataDir()` | `filesDir/engines/<engineId>/` (created on demand) |
| `languageTag` | first locale of the current configuration |

Each engine gets its **own data directory**, so one backend's learned data never mixes
with another's.

To add an engine, see [engine.md § Adding an engine](engine.md#adding-an-engine).

## The IME service

`T9InputMethodService` extends `InputMethodService` and is also a `LifecycleOwner`,
`ViewModelStoreOwner` and `SavedStateRegistryOwner`, which Compose needs.

### State

Every edit the service makes to the editor is mirrored in a `SelectionTracker`
(`SelectionTracker.kt`, pure Kotlin, unit-tested), which knows where the caret and
composing region should be. Editors apply an IME's edits and report selections
asynchronously, so the keyboard never trusts text read back straight after its own edit
and never treats a late selection report as a caret move.

All UI-visible state lives in the service as Compose `mutableStateOf` fields:
`composition`, `nextWords`, `shiftState`, `languageTag`, `layer` (current pane),
`predictionOn`, `newWord` (the save-this-word offer), `longPressOptions`,
`stripLetters`, `metrics` (size), `resizing`, `clips` and `selecting`.
`KeyboardScreen` is stateless. It receives these values and reports `KeyAction`s back
through a single `onAction` callback.

### Event flow

```
key press ─► KeyAction ─► handleAction()
                            │ engine not loaded yet? queue it (max 24), replay later
                            ▼
                         DebugLog.guard { dispatch(engine, action) }
                            │ an exception is logged, never crashes the keyboard
                            ▼
              engine call ─► Composition ─► setComposingText / commitText
                                         └► Compose state updated ─► recomposition
```

`KeyAction` (in `ui/KeyAction.kt`) is a sealed interface covering everything the UI can
ask for: digits, candidate selection, literals, letter locks, the `@` key, space,
backspace, shift, enter, layer switches, language and IME switching, the editing-pane
actions, and clipboard management.

### Lifecycle and Android callbacks

| Callback | What happens |
|---|---|
| `onCreate` | Configure `DebugLog`, start `ClipboardHistory`, load size preferences, and launch the engine load on `Dispatchers.IO`. When the engine arrives: restore the saved language, then replay queued key actions |
| `onCreateInputView` | Attach the ViewTree owners to the IME window's decor view, then return a `ComposeView` hosting `KeyboardScreen` |
| `onWindowShown` / `onWindowHidden` | Re-attach owners, then drive the lifecycle `START/RESUME` and `PAUSE/STOP`. A visible IME window is the real "resumed" state |
| `onStartInput` | Classify the field, read up to 64 characters before the caret, call `engine.startSession`, set up punctuation for the field and language, and arm shift only if the field wants sentence caps **and** the caret is really at a sentence start |
| `onStartInputView` | Reset to the main pane and refresh clipboard items |
| `onUpdateSelection` | Classify the report with `SelectionTracker` (expected / belated / moved) and, only on a real move, re-open the word the caret was placed in. See [keyboard-ui.md](keyboard-ui.md#re-editing-a-word) |
| `onFinishInput` | `engine.endSession()`, which flushes learned data |
| `onDestroy` | Stop the clipboard listener and end the session. The engine is **not** closed because it is cached for the process |

> **Compose inside an IME.** Compose finds its window recomposer from the *root* of the
> view hierarchy, not from the `ComposeView`. `setInputView()` places the view inside
> the IME's own decor, whose root has no lifecycle owners. Setting owners only on the
> `ComposeView` crashes on first show with `ViewTreeLifecycleOwner not found`.
> `attachOwnersToWindow()` also sets them on `window.window.decorView`, and it runs both
> at view creation and on every window show.

### Threading

- Engines are called **only from the main thread** and do not need to be thread-safe.
- `initialize()` (dictionary parsing) runs on `Dispatchers.IO`.
- `PhrasesViewModel` in the settings activity gets the same cached engine through
  `Engines.create`, and runs its user-dictionary operations on `Dispatchers.IO`.

## Field classification and the learning policy

`EditorFields.kt` turns Android `inputType`/`imeOptions` ints into engine concepts. It
works on plain ints, so it can be unit-tested on the JVM:

| Android input | `FieldType` | Learns? |
|---|---|---|
| `TYPE_CLASS_NUMBER` (including numeric passwords) | `NUMBER` | no |
| `TYPE_CLASS_PHONE` | `PHONE` | yes |
| text + `PASSWORD` / `VISIBLE_PASSWORD` / `WEB_PASSWORD` | `PASSWORD` | no |
| text + `EMAIL_ADDRESS` / `WEB_EMAIL_ADDRESS` | `EMAIL` | yes |
| text + `URI` | `URI` | yes |
| text + `FILTER` | `SEARCH` | yes |
| other text | `TEXT` | yes |
| any field with `IME_FLAG_NO_PERSONALIZED_LEARNING` | (incognito) | no |

The engine enforces this in `TrieEngine.shouldLearn()`. A field that is not allowed to
learn still updates next-word context but records nothing. Tests in
`EditorFieldsTest` cover every password variation, because a regression there would
leak passwords into the user dictionary.

## Storage

| Data | Location | Format | Backed up? |
|---|---|---|---|
| Learned words | `files/engines/trie/learned-words.tsv` | `word⇥uses⇥added-epoch-ms`, versioned header | **No** |
| Learned bigrams | `files/engines/trie/learned-bigrams.tsv` | `previous⇥next⇥count` | **No** |
| Saved phrases | `files/engines/trie/user-phrases.tsv` | `phrase⇥weight⇥added-epoch-ms⇥uses` | **No** |
| Hidden dictionary words | `files/engines/trie/hidden-words.txt` | one word per line | **No** |
| Settings | `shared_prefs/settings.xml` | engine id, language, scale, bottom inset, debug flag | Yes |
| Debug log (opt-in) | `<external-files>/logs/modern-t9.log` (+ `.1.log`) | text, rotates at 512 KB | No |
| Clipboard history | memory only, 25 entries max | — | never written |

All files are plain text so they can be inspected, edited and deleted by hand. The
formats are documented in [engine.md § Persistence](engine.md#persistence).

**Backup policy.** `allowBackup="true"` with allowlist rules in
`res/xml/backup_rules.xml` (API 26–30) and `res/xml/data_extraction_rules.xml`
(API 31+). Each lists only `sharedpref/settings.xml`, for both cloud backup and device
transfer. The personal dictionaries are excluded because they are not listed, so they
never leave the phone.

## Privacy by construction

- **No permissions are declared.** Without `INTERNET` the OS refuses network sockets
  even if code tried to open one, and there is no networking code.
- **No analytics, ads, telemetry or crash reporting.** The only dependencies are
  AndroidX, Compose, Kotlin and `androidx.emoji2`.
- **The debug log records event kinds, never content.** `KeyAction.name()` reduces a
  literal to its length (`Literal(1)`) and never logs digits, words, candidates or clips.
- **Clipboard history** is only collected while the keyboard is the active IME and is
  never persisted.
- **The emoji font.** `androidx.emoji2`'s initialiser asks the device's downloadable font
  provider for an up-to-date emoji font. No user data is involved, and it is disclosed
  in `PRIVACY.md`. Removing the `EmojiCompatInitializer` through a manifest
  `tools:node="remove"` entry is an option if that call is unwanted.
- **The APK carries no opaque metadata.** The release build drops AGP's
  `dependenciesInfo` signing-block blob and `vcsInfo`. See
  [release-process.md](release-process.md#reproducible-builds).

## Manifest

- One `<service>`, `.T9InputMethodService`: `BIND_INPUT_METHOD`, exported, with
  `directBootAware="true"` so it works on the lock screen. It registers no boot
  receivers and does no background work.
- One `<activity>`, `.SettingsActivity`, which is the launcher entry and the IME's
  `settingsActivity`.
- `res/xml/method.xml` declares two subtypes, `en-US` and `es-419`, so the system
  language switcher lists them, and sets `supportsSwitchingToNextInputMethod`.
- R8 keep rules (`proguard-rules.pro`) keep every `EngineFactory` implementation and
  the `engine` interfaces, since engines are looked up through the interface.
