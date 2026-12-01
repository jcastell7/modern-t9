# Build, Test and Install

## Prerequisites

| Requirement | Notes |
|---|---|
| **JDK 17 or newer** | Bytecode targets 17. Any newer JDK works because no toolchain is requested. CI uses Temurin 17 |
| **Android SDK** | `platforms;android-36` and **`build-tools;35.0.0`** (pinned through `buildToolsVersion`) |
| Gradle | Not needed. The wrapper downloads Gradle 9.3.1 and checks its SHA-256 |
| A device or emulator | Android 8.0 (API 26) or newer |

```bash
sdkmanager "platforms;android-36" "build-tools;35.0.0"
```

If Gradle cannot find the SDK, set `ANDROID_HOME` or create `local.properties`
(gitignored):

```properties
sdk.dir=/home/<you>/Android/Sdk
```

`gradle.properties` turns on parallel builds, the build cache and the configuration
cache, and gives the Gradle JVM `-Xmx3g`. Lower that value on memory-constrained
builders.

### Toolchain versions

From `gradle/libs.versions.toml`:

| | Version |
|---|---|
| Android Gradle Plugin | 8.7.3 |
| Kotlin (+ Compose compiler plugin) | 2.0.21 |
| Compose BOM | 2024.12.01 (Material 3) |
| AndroidX core-ktx / lifecycle / activity-compose | 1.15.0 / 2.8.7 / 1.9.3 |
| emoji2-emojipicker | 1.6.0 |
| JUnit | 4.13.2 |

## Build

```bash
./gradlew :app:assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk

./gradlew :app:assembleRelease
# → app/build/outputs/apk/release/app-release.apk
```

The release build runs **R8 minification and resource shrinking**, which takes the APK
from about 14 MB (debug) to about 4 MB. It is signed only when a valid
`keystore.properties` exists. Otherwise it builds **unsigned** and does not fail, which
is what F-Droid's build server and forks need. See
[release-process.md](release-process.md#signing).

Release-only settings in `app/build.gradle.kts`, all there to make the build
reproducible and auditable:

- `buildToolsVersion = "35.0.0"`: the same `aapt2`/`d8` on every machine
- `vcsInfo { include = false }`: no git metadata in the APK
- `dependenciesInfo { includeInApk = false; includeInBundle = false }`: no Play-only
  dependency blob in the signing block
- v1 signing off, v2 and v3 on (minSdk 26 does not need v1)

## Test

All tests are plain JVM unit tests (JUnit 4). No emulator or Robolectric is needed.

```bash
./gradlew test                        # everything (app runs debug + release unit tests)
./gradlew :engine-api:test
./gradlew :engine-trie:test
./gradlew :app:testDebugUnitTest
./gradlew test --rerun-tasks          # ignore Gradle's up-to-date cache
```

Reports are written to `<module>/build/reports/tests/…/index.html`. The app module sets
`unitTests.isReturnDefaultValues = true`, so `android.jar` stubs return defaults instead
of throwing.

### What is covered

| Module | Tests | Suites |
|---|---:|---|
| `engine-api` | 40 | `KeypadTest` (E.161 mapping, folding, collisions such as `gold` = 4653), `ExtendedEncodingTest` (emails/URLs, never null), `SpanishEncodingTest` (`ñ`, accents), `PunctuationTest` (cycles per field and language), `ModelTest` |
| `engine-trie` | 272 | `DigitTrieTest` (insert, exact, best-first completions, remove), `LearnedStoreTest` (TSV round-trip, legacy format, malformed lines), `TrieEngineTest` / `TrieEngineBehaviourTest` (sessions, field policy, selection bounds, missing dictionary), `RankingTiersTest`, `UsageAndCompletionsTest` (usage bonus, completions), `SingleLetterWordsTest`, `PhraseTest`, `SymbolKeyAndNewWordTest` (`@` continuation, `isKnown`), `LocksAndApostropheTest`, `CaretTest`, `EditingAndLettersTest`, `AccentsAndComposingTest`, `MultiLanguageTest`, `BilingualTest`, `NumbersAndDeletionTest` (literal digits, saved numbers, full exact-length list, learning only known words, hiding/restoring, editing inside a word) |
| `app` | 78 | `EditorFieldsTest` (every password/email/URI/number variant, incognito), `ShiftStateTest`, `EnginesRegistryTest` (lookup, fallback), `MultiTapTest`, `PunctuationCyclerTest`, `ClipboardHistoryTest`, `WordsFileTest`, `KeyboardMetricsTest`, `SelectionTrackerTest` (expected / belated / moved reports, resync) |

Some behaviours these tests pin down:

- Every password variation maps to `PASSWORD`, so passwords never reach the learned
  store.
- A missing dictionary gives literals only, never a crash. Malformed persistence lines
  are skipped.
- Learned data survives rebuilding the engine from disk.
- A picked phrase is reinforced as a phrase and never learned as a plain word.
- Switching to an unknown language is refused and changes nothing.
- An out-of-range `selectCandidate` returns null and leaves state as it was.

### Not covered

`T9InputMethodService` and the Compose UI are tested only by hand on devices. Anything
that needs a real window attach, such as the Compose ViewTree-owner issue described in
[architecture.md](architecture.md#lifecycle-and-android-callbacks), cannot be caught by
JVM tests. Instrumented tests are the obvious next step.

## Install on a device

Enable developer options (tap **Build number** seven times), then **USB debugging**.

```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
# or build and install in one step:
./gradlew :app:installDebug
```

Wireless debugging (Android 11+):

```bash
adb pair <phone-ip>:<pair-port>
adb connect <phone-ip>:<port>
```

### Enable the keyboard

Android requires an explicit opt-in for every IME:

1. Open **Modern T9** from the launcher.
2. **Enable keyboard in system settings**, switch Modern T9 on, and accept the standard
   third-party keyboard warning.
3. **Switch to Modern T9**, or use the keyboard-switch icon in any text field.

From a shell:

```bash
adb shell ime list -a -s
adb shell ime enable io.github.jcastell7.modernt9/.T9InputMethodService
adb shell ime set    io.github.jcastell7.modernt9/.T9InputMethodService
```

## Verify the build

```bash
# Permissions: expect none declared by the app (AndroidX may list its own
# DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION, which is not a user-facing capability)
aapt2 dump permissions app/build/outputs/apk/release/app-release.apk

# SDK levels and the IME service
aapt2 dump badging app/build/outputs/apk/release/app-release.apk | grep -E 'sdkVersion|package'

# Signature (release)
apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk
```

Inspect learned data on a **debug** build (`run-as` needs a debuggable APK):

```bash
adb shell run-as io.github.jcastell7.modernt9 ls files/engines/trie/
adb shell run-as io.github.jcastell7.modernt9 cat files/engines/trie/learned-words.tsv
adb shell run-as io.github.jcastell7.modernt9 cat files/engines/trie/user-phrases.tsv
```

## Diagnostics

`DebugLog` is an opt-in event log that also works on **release** builds, where
`run-as` is unavailable.

- Turn it on in Settings → Diagnostics → Debug log. It is off by default.
- It records lifecycle events, the kind of each key action, engine load time, language
  switches, caret moves and the stack trace of any caught exception. **It never records
  typed content**: no digits, words, candidates or clipboard text. `KeyAction.name()`
  reduces a literal to its length.
- It writes to `<external-files>/logs/modern-t9.log`, rotating once to `.1.log` at
  512 KB. The file is excluded from backup and removed on uninstall.
- Every entry also goes to logcat under the `ModernT9` tag, whether the file log is on
  or off.

```bash
adb pull /sdcard/Android/data/io.github.jcastell7.modernt9/files/logs/modern-t9.log
adb logcat -s ModernT9 Engines AndroidRuntime
```

The exact pull command for the device is shown in the Diagnostics section, along with
the last 40 lines.

Every key action runs inside `DebugLog.guard`, so a handler that throws is logged and
does not crash the keyboard. When reporting a bug, include the device, the Android
version, **the app the keyboard was used in**, and the log.

## Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `SDK location not found` | Set `ANDROID_HOME` or create `local.properties` |
| `Failed to find Platform SDK … android-36` / build-tools 35.0.0 | `sdkmanager "platforms;android-36" "build-tools;35.0.0"` |
| `Cannot find a Java installation … languageVersion=17` | A module is asking for a toolchain. Use `jvmTarget` + `source/targetCompatibility` as the existing modules do, not `jvmToolchain(17)` |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | The installed build has a different signing key (debug vs release, or GitHub vs F-Droid). Uninstall first, which also loses learned words |
| Release APK installs but is unsigned | `keystore.properties` is missing, points at a missing file, or still has `storePassword=CHANGE_ME` |
| Keyboard missing from the picker | Enable it in system input-method settings first |
| Crash on first show: `ViewTreeLifecycleOwner not found` | The owners must also be set on the IME window decor view (`attachOwnersToWindow()`) |
| Nothing is learned | Expected in password, number and incognito fields |
| An engine change has no effect | The engine is cached for the process. Switch to another keyboard and back, or force-stop the app |
| Gradle out of memory | Lower `-Xmx3g` in `gradle.properties` |
| `Internal compiler error` with `IllegalArgumentException: 25.0.4.1` (or another JDK version) | Gradle reused a Kotlin compile daemon started by another tool (for example an IDE's Java extension) on a JDK that Kotlin 2.0.21 cannot parse. Compile in-process: `./gradlew test -Pkotlin.compiler.execution.strategy=in-process`, or stop that daemon |
| Tests fail with `Unresolved reference` for a class that exists | A stale incremental-compilation cache: `./gradlew :<module>:clean` and rebuild |
