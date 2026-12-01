# Release Process

Releases are **tag-driven**. Pushing `v<versionName>` makes GitHub Actions test, build,
sign, verify and publish the APK. F-Droid picks up the same tags and reads its store
listing from `fastlane/` in this repository.

## Versioning

Both values are literals in `app/build.gradle.kts`, so tooling such as F-Droid's
`checkupdates` can parse them:

```kotlin
versionCode = 5          // integer, +1 every release
versionName = "1.0.4"    // semver; the tag is "v" + this
```

| Rule | Enforced by |
|---|---|
| Tag is `v<versionName>` exactly | the release workflow fails on a mismatch |
| `versionCode` goes up by one each release | convention. F-Droid and Android refuse downgrades |
| A changelog exists for the new `versionCode` in **both** locales | convention. F-Droid shows it |
| A tag with a hyphen (`v1.1.0-rc1`) is a pre-release | the release workflow adds `--prerelease` |

### Release history

| Tag | versionCode | Change |
|---|---:|---|
| `v1.0.0` | 1 | First public release: en-US + es-419 (bilingual mode), learned words, phrases, ABC multi-tap, editing pane, clipboard history, emoji |
| `v1.0.1` | 2 | Store listing (fastlane text, screenshots, Spanish translation). Gradle wrapper validation in CI and a pinned `distributionSha256Sum` |
| `v1.0.2` | 3 | Engine modules target Java 17 bytecode without demanding a JDK 17 toolchain, so the project builds on any JDK ≥ 17 |
| `v1.0.3` | 4 | Reproducible builds: `buildToolsVersion` pinned, `vcsInfo` excluded from the APK |
| `v1.0.4` | 5 | The `dependenciesInfo` signing-block blob is excluded from the APK |

The keyboard's behaviour has not changed since 1.0.0. Releases 1.0.1–1.0.4 changed only
packaging and the build.

## Store metadata (`fastlane/`)

```
fastlane/metadata/android/
├── en-US/
│   ├── title.txt                 "Modern T9"
│   ├── short_description.txt     ≤ 80 characters
│   ├── full_description.txt
│   ├── changelogs/<versionCode>.txt
│   └── images/ icon.png, featureGraphic.png, phoneScreenshots/1-4.png
└── es/
    ├── title.txt, short_description.txt, full_description.txt
    └── changelogs/<versionCode>.txt
```

F-Droid reads this directory **from the release tag**, not from `main`, so metadata
changes must be committed before tagging. Images are shared from `en-US`.

## CI: `.github/workflows/ci.yml`

Runs on every push to `main`, every pull request, and on demand. It needs **no
secrets**, so pull requests from forks run green.

1. `actions/checkout@v4`
2. **`gradle/actions/wrapper-validation@v4`**: checks `gradle-wrapper.jar`, the only
   binary in the repository and one that every build runs, against the checksums of
   official Gradle releases
3. Temurin JDK 17
4. Installs `platforms;android-36` and `build-tools;35.0.0` explicitly, rather than
   relying on whatever the runner image ships
5. `gradle/actions/setup-gradle@v4` (caching)
6. `./gradlew test`, then `./gradlew :app:lintRelease`, then `./gradlew :app:assembleDebug`
7. Uploads test and lint reports as artifacts (14 days), **even when the build fails**

Runs on the same ref cancel each other (`concurrency: ci-${{ github.ref }}`).
Permissions are `contents: read`.

## Release: `.github/workflows/release.yml`

Triggered by a pushed `v*` tag. It uses `contents: write`.

| Step | Purpose |
|---|---|
| Checkout (full history) | release notes are generated from history |
| JDK 17, SDK packages, Gradle | same as CI |
| **Check tag = `versionName`** | refuses to run from a branch, and fails if `v<versionName>` ≠ the tag |
| `./gradlew test` | no release without green tests |
| **Write signing config** | decodes `KEYSTORE_BASE64` into `$RUNNER_TEMP/release.jks` and writes `keystore.properties`. **Fails if the secret is missing**, because the build would otherwise quietly produce an unsigned APK |
| `./gradlew :app:assembleRelease` | the minified, signed APK |
| **`apksigner verify --print-certs`** | proves the signature exists. An unsigned APK fails here |
| Rename + checksum | `modern-t9-<version>.apk` and `modern-t9-<version>.apk.sha256` |
| `gh release create` | attaches both files. The notes contain install instructions, the SHA-256 and `sha256sum -c` instructions, followed by GitHub's generated notes |
| Remove keystore (`if: always()`) | the key never stays in the workspace, even after a failure |

Secret values reach the job only as environment variables, never on a command line,
and Actions masks them in logs. Only first-party actions are used, plus the `gh` CLI
that comes with the runner.

### Required repository secrets

Settings → Secrets and variables → Actions:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | `base64 -w0 <release keystore>.jks` |
| `KEYSTORE_PASSWORD` | store password |
| `KEY_ALIAS` | key alias inside the keystore |
| `KEY_PASSWORD` | key password (same as the store password for PKCS12) |

## Signing

- The release key is a **PKCS12 keystore kept outside the repository**. `*.jks` and
  `keystore.properties` are gitignored.
- Local release builds read `keystore.properties` at the repository root:

  ```properties
  storeFile=/absolute/path/to/modern-t9-release.jks
  storePassword=…
  keyAlias=…
  keyPassword=…
  ```

- Signing is enabled only when `storeFile` exists and `storePassword` is not
  `CHANGE_ME`. Otherwise `assembleRelease` succeeds **unsigned**. That is intended for
  forks and for F-Droid, and it is why the release workflow checks the signature
  itself.
- APK Signature Scheme **v2 + v3**. v1 is disabled.

> **Back the keystore up somewhere durable.** If it is lost, existing installs can
> never be updated. Users would have to uninstall, which deletes their learned words,
> because those are deliberately excluded from backup.

## Reproducible builds

The goal is that anyone rebuilding a tag gets the **same APK bytes apart from the
signature**. This lets F-Droid verify and publish the developer-signed APK instead of
re-signing with its own key. These settings make that possible:

| Setting | Why |
|---|---|
| `buildToolsVersion = "35.0.0"` (and CI installs exactly that) | otherwise AGP uses whichever build-tools are installed, and `aapt2`/`d8` output differs between machines |
| `vcsInfo { include = false }` | AGP otherwise embeds `META-INF/version-control-info.textproto` (repo URL, branch, commit), which differs between checkouts |
| `dependenciesInfo { includeInApk = false }` | AGP otherwise writes a Play-only dependency proto into the APK signing block, and F-Droid's scanner rejects unexpected signing blocks |
| Gradle distribution pinned by `distributionSha256Sum` | the wrapper verifies the exact Gradle 9.3.1 zip |
| Engine modules use `jvmTarget`, not `jvmToolchain` | builds on whatever JDK the builder has |

**Keep these settings aligned.** Changing AGP, Gradle, build-tools or the CI JDK without
updating the pin and CI together makes rebuilds diverge from the published APK. With
F-Droid verifying against the published binary, that blocks the release.

## F-Droid

F-Droid builds from source using a metadata file in the
[`fdroiddata`](https://gitlab.com/fdroid/fdroiddata) repository,
`metadata/io.github.jcastell7.modernt9.yml`:

```yaml
Categories:
  - Keyboard & IME
  - Writing
License: GPL-3.0-or-later
SourceCode: https://github.com/jcastell7/modern-t9
IssueTracker: https://github.com/jcastell7/modern-t9/issues
Changelog: https://github.com/jcastell7/modern-t9/releases

AutoName: Modern T9

RepoType: git
Repo: https://github.com/jcastell7/modern-t9.git
Binaries: https://github.com/jcastell7/modern-t9/releases/download/v%v/modern-t9-%v.apk

Builds:
  - versionName: 1.0.4
    versionCode: 5
    commit: <full 40-character hash of the v1.0.4 tag>   # git rev-list -n1 v1.0.4
    subdir: app
    gradle:
      - yes

AutoUpdateMode: Version
UpdateCheckMode: Tags
CurrentVersion: 1.0.4
CurrentVersionCode: 5
```

Notes:

- **No `Name`/`Summary`/`Description`** in the YAML. Values there override
  `fastlane/`, including the Spanish translation.
- **`Binaries:`** turns on reproducible-build verification. F-Droid rebuilds the tag,
  compares it with the GitHub release asset, and publishes the developer-signed APK if
  only the signature differs. That asset name (`modern-t9-<versionName>.apk` under tag
  `v<versionName>`) is what the release workflow produces. **Do not rename it.**
- Without `Binaries:`, F-Droid signs with its own key. That decision **cannot be
  changed after the app is published**. GitHub and F-Droid installs would then have
  different keys and could not update each other.
- `commit` must be the full hash, not a tag name.
- Validate locally with `fdroidserver`: `fdroid readmeta`, `fdroid rewritemeta`,
  `fdroid checkupdates`, `fdroid lint`, then `fdroid build -v -l
  io.github.jcastell7.modernt9`.
- Once the app is accepted, `AutoUpdateMode: Version` + `UpdateCheckMode: Tags` mean
  F-Droid's `checkupdates` bot notices each new `v*` tag and opens the update merge
  request itself. No more manual metadata edits are needed for routine releases.

Things that break the automation: a release that needs different build steps (a new
SDK platform on the build server, an NDK, a `prebuild` line), or one that no longer
reproduces.

## Checklist for a release

```bash
# 1. Bump the version
$EDITOR app/build.gradle.kts            # versionCode += 1, versionName = "X.Y.Z"

# 2. Write the changelogs (named for the NEW versionCode)
$EDITOR fastlane/metadata/android/en-US/changelogs/<versionCode>.txt
$EDITOR fastlane/metadata/android/es/changelogs/<versionCode>.txt

# 3. Verify locally
./gradlew test :app:lintRelease :app:assembleRelease

# 4. Commit, tag, push
git commit -am "Release X.Y.Z"
git tag -a vX.Y.Z -m "Modern T9 X.Y.Z"
git push origin main vX.Y.Z
```

Then:

- [ ] The Release workflow is green, and the job log shows `apksigner` verifying the
      certificate.
- [ ] The release page has `modern-t9-X.Y.Z.apk` and its `.sha256`.
- [ ] Download the published APK, check `sha256sum -c`, and install it on a device.
      The APK that ships should be the one that was tested.
- [ ] If the build configuration changed, check that the F-Droid rebuild still matches.
- [ ] If anything about data handling changed, update `PRIVACY.md` and its date.
- [ ] Before tagging, `git ls-files` must show no keystore, APK, corpus file or anything
      else that should not be published. A pushed tag cannot be un-published.
