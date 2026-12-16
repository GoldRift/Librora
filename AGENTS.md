# Librora

Native Android ebook and audiobook downloader with a local library. It finds files, downloads them, and opens them in an external reader or player; it does not read, play, host, or serve content. Package `com.goldrift.librora`, one `:app` module, minSdk 26, no Google Play Services.

`ROADMAP.md` is the product and architecture spec. Read its section for the area you touch before coding. The settled-decisions table (§2), architecture (§3), and review resolution (§11) are binding; do not quietly redesign them. The repo is still the Compose scaffold: most planned libraries and packages do not exist yet.

## Workflow

- Work on the checked-out branch. If asked to create one, use `feat/<slug>`, `fix/<slug>`, `chore/<slug>`, `docs/<slug>`, or `test/<slug>`.
- Commit only when asked. Use Conventional Commits and one logical change per commit. Never push, open a PR, or create a tag unless asked.
- Releases use annotated `vMAJOR.MINOR.PATCH` tags. The tag message becomes the release and `latest.json` notes, so group user-facing changes under `feat:` / `fix:` and omit docs-only commits.
- Before returning: changed behavior is verified (a test where warranted below, otherwise build or screenshot checks), relevant checks pass, and release artifacts are untouched unless you are cutting a release.

## Checks

From the repo root:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.FooTest'
./gradlew :app:assembleDebug
```

- Kotlin or JVM logic changed: run the unit tests.
- UI, manifest, resources, or dependencies changed: also run `assembleDebug`.
- `app/src/test` is JVM-only. `app/src/androidTest` needs a device. Do not run `connectedDebugAndroidTest` or lint unless asked. If something could not be verified, say so and list what to tap.

## Extension dev loop

Edit `extensions/<id>/main.js`, then `./gradlew :app:pushDevExtensions` pushes it to a connected device and relaunches the debug app, which installs it at startup (`DevExtensionLoader`, debug builds only). No signing, publishing, or version bump needed.

`extensions/` is a git submodule of Librora-extensions (the single authoring home; run `git submodule update --init` after clone). Commit extension changes inside the submodule, then bump the gitlink here. Fresh installs ship no sources: users add a repo in Settings > Sources, or a debug build uses the dev folder above.

## Build and toolchain

- Gradle 9.6.0, AGP 9.5.3, Kotlin 2.2.10, Compose BOM 2026.02.01. Versions live in `gradle/libs.versions.toml`.
- AGP 9 has built-in Kotlin. Do not add `org.jetbrains.kotlin.android`; the only Kotlin plugin is `kotlin-compose`.
- `compileSdk` and `targetSdk` are 37 through `compileSdk { version = release(37) }`; ROADMAP's targetSdk 36 is stale. Trust the build file and do not downgrade it without asking.
- `gradle/gradle-daemon-jvm.properties` requests a Java 25 daemon through Foojay. Leave it alone; the launcher may be Java 21.
- Configuration cache is on. Use `--no-configuration-cache` only to diagnose a configuration-phase failure.
- Release shrinking uses `buildTypes.release.optimization { ... }` and `app/src/main/keepRules/`, not `isMinifyEnabled` or `proguardFiles`.
- Stay in `:app`. Split modules only after the extension runtime and download engine stabilize (ROADMAP §3.1). Package by feature under `com.goldrift.librora`, not by layer.
- Planned dependencies (Hilt, Room, OkHttp, Jsoup, Coil, DataStore, Navigation Compose) are not in the catalog yet. Add versions to `libs.versions.toml`, then to `app/build.gradle.kts`. Coroutines and Flow only; no LiveData.
- Before building the e-ink system, verify the BOM's Material3 actually exposes the MotionScheme, no-ripple Indication, and elevation overrides that ROADMAP §3.10 assumes.

## Architecture invariants

These are the expensive mistakes. ROADMAP §3 has the detail.

- **Model:** Work → Asset → AssetSource. `Asset.contentKey` is the identity (`mediaType:MD5:...`, `mediaType:BTIH:...[:fileId]`, or a provisional source key). Keep one Asset per contentKey and exactly one primary AssetSource. Never silently merge an ebook with an audiobook. BTIH is torrent identity, not a file hash. Z-Library starts provisional and folds into the MD5 asset when the file hash is known. Downloads keep the source file name (sanitized, format extension), falling back to `Author - Title (Year).ext`; names the library invents for imports carry the hash suffix.
- **Search:** fan out to enabled sources in parallel and stream partial results. No first-hit waterfall. Merge in memory by contentKey; write Room rows only when the user adds a result or starts a download. Merely showing a result must not pollute the library.
- **Sources:** JS extensions (manifest.json plus main.js) behind the host bridge contract in ROADMAP §3.3, covered by conformance tests (ROADMAP §5). Hosts come from the extension manifest, refreshed by signed repository updates; there is no mirror catalogue. Validate URLs (HTTPS, standard port, no userinfo, no private/loopback/link-local hosts) and revalidate every redirect. Do not invent AudiobookBay selectors; capture fixtures first (ROADMAP §10). Legacy v1 backup `abbBaseUrl` imports into the ABB extension `baseUrl` setting.
- **Responses:** all search and download paths use the shared `ResponseClassifier` order: challenge → `Retry-After` → jittered 429/5xx backoff → other 4xx permanent → 2xx success. Do not reclassify inside an adapter.
- **E-ink is a first-class mode:** zero-duration motion, no `animate*AsState`, `AnimatedVisibility`, `Crossfade`, or animated navigation; explicit `None` NavHost transitions; no ripple; no elevation, shadows, blur, or alpha fades; static percentage progress; no pull-to-refresh. Every new screen needs an e-ink variant.
- **Downloads:** a foreground `dataSync` service owns active work. WorkManager is only for reconciliation at 15-minute-or-longer intervals, never 30-second TorBox polling. Stream to an app-private `.part`, resume with Range, treat 416 as complete and a 200 as truncate-and-restart. Write order is SAF document → Room transaction → delete `.part`.
- **TorBox:** `createtorrent` is `application/x-www-form-urlencoded` with a `magnet` field, not multipart. Use Bearer auth plus the `token` query parameter for `requestdl`. A presigned URL is a secret: never log, persist, or back it up. Download one selected audio file; zip and extraction are v2. Reuse cached or completed torrents and delete failed ones.
- **Security:** the TorBox API key is the only stored secret. Encrypt it with Keystore or Tink. Never log or persist tokens, cookies, `Authorization`, or presigned URLs; redact errors and source URLs before Room and backup. `allowBackup` must be `false` on every API level, even though the scaffold manifest still says `true`. TLS only. No analytics, telemetry, GMS, or WebView outside challenge pages.
- **Updater and release:** fixed `latest.json` URL, one universal APK, `versionCode = major * 10000 + minor * 100 + patch` with minor and patch below 100. Check size and SHA-256 while streaming into `PackageInstaller`; the system signer and package check is the authority. Upload the APK, then `SHA256SUMS`, then `latest.json` last. Signing secrets are `LIBRORA_*`.

## Repo skills

- `mobile-android-design`: new Material 3 screens and Navigation Compose. E-ink rules in this file override its defaults.
- `jetpack-compose-performance`: profiling or fixing jank and recomposition. Most animation guidance does not apply in e-ink mode.
- `tdd`: complex test-first design or a new seam only.
- `unslop`: long-form docs such as README and release notes only. Load `.agents/skills/unslop/SKILL.md`; it is hidden from auto-invocation.

## Testing and writing

- **Red before green, when a test is warranted:** write a failing test at a public seam before implementing, one vertical slice at a time. Name the seam first. Do not load the `tdd` skill for routine work; use it only for complex test-first design or a new seam.
- **Not every change needs a test.** Removals, copy changes, constant tweaks, and trivial wiring are verified by build and screenshots. Add a test only for new behavior, branches, parsers, or failure paths where a regression would go unnoticed.
- **Good tests:** assert independent known-good literals through public interfaces. A test must fail when the production code is deleted or stubbed; if it survives, delete the test. Never mock internals or recompute implementation logic in the assertion.
- **Do not add useless tests:** language or framework guarantees, round-trips whose expected value comes from the input (including DataStore/Room set-then-get with no independent literal), constants against their own literals, design-token pins (colors, type sizes, shapes), enum-to-label and copy pins, source-text greps, tests of test fakes, and re-tests of one-line delegates. Delete them when you find them, even in passing. Deleting a behavior deletes its test; do not replace it with a pin of what remains.
- **Plain prose:** active voice, short concrete sentences, no AI filler, no em dashes, no decorative emojis. Applies to docs, UI strings, and release notes.
- **Comments:** write self-explanatory code. Comment only protocol quirks, workarounds, invariants, ordering or lifetime constraints, or magic values. No narration, banners, or doc blocks restating a signature. Do not comment untouched code.
