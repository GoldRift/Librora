# Librora — Android ebook and audiobook downloader

## Steps

- [x] S0 — Scaffold the app, design system and e-ink foundation
- [x] S1 — Build the data layer: Room, DataStore, Keystore and the Work/Asset model
- [x] S2 — Build the source adapter framework and the open-slum.org mirror catalogue
- [x] S3 — Implement LibGen and AudiobookBay adapters (no bot gates)
- [x] S4 — Implement the TorBox pipeline and the foreground download service
- [x] S5 — Z-Library, the native DiamWall solver and the ebook download path (contracts below)
- [x] S6 — Unified search: fan-out, merge, provenance, pagination and the Search screen (contracts below)
- [ ] S7 — Build the Downloads screen: progress, controls and resume (contracts below)
- [ ] S8 — Build the library: import, tags, sort/filter, open, export and delete
- [ ] S9 — Build the full e-ink profile and device detection
- [ ] S10 — Build settings, source health, backup and the in-app APK updater
- [ ] S11 — Harden security, privacy, legal notices and failure handling
- [ ] S12 — Test the device matrix, fixtures, TorBox contracts and e-ink screens
- [ ] S13 — Add the release CI, latest.json and checksums; release on GitHub with Obtainium instructions

Anna's Archive and WeLib are deferred. See §12.

## Conventions & Verification

- **Base branch:** `main`. One branch per step (`step-<id>-<slug>`), nothing committed to `main` directly.
- **Unit tests:** `./gradlew :app:testDebugUnitTest` (first run about 2 minutes).
- **One class or package:** `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.sources.zlibrary.*'`
- **Build check** after DI, manifest, resource or dependency changes: `./gradlew :app:assembleDebug`
- **Red before green:** the failing test lands before the production code, at a public seam.
- **Fixtures:** committed under `app/src/test/resources/fixtures/<source>/` with provenance in that folder's `README.md`. `.ref/` is git-excluded; only trimmed fixtures are committed from it.
- **No live-network tests.** Unit tests never reach a real host.
- **Device-only checks** are listed as manual taps and are not run by the step.
- **Commits:** Conventional Commits, one logical change per commit.

## Phase 1 — S5: Z-Library, the DiamWall solver and the ebook download path

LibGen already resolves a download link but nothing carries it to the engine (§3.7). This phase finishes one gated source and the shared ebook path, so S6 can fan out to sources that all reach a file.

### - [x] Step S5.1: DiamWall tiers and the native 503 solver (`step-s5-1-diamwall-solver`)

- **Goal:** A Z-Library 503 proof-of-work page is solved natively, and the browser-only DiamWall tier is reported as blocked instead of retried.
- **In Scope:**
  - `ChallengeSignal` gains a `solvable` flag (default false). `ChallengeDetector` reports `solvable = true` only for the DiamWall 503 PoW page: status 403/429/503 plus the captured markers (`Checking your browser`, inline `js-sha1`, `c_token=`/`c_time=` assignment).
  - The DiamWall browser-only tier is recognised on any 5xx by `Access Denied | DiamWall`, the `/.well-known/diamwall/` iframe or the DiamWall title, and reported with `solvable = false`. `ResponseClassifier` answers CHALLENGE for it and never RETRY, so it is not backed off or replayed.
  - `DiamWallChallenge` parser reads the seed string and the comparison index from the page's rotated config array, without executing JavaScript.
  - `DiamWallSolver` searches the counter: the first index whose SHA-1 of `seed + counter` has `0xb0` and `0xb` in the two compared bytes. It returns the answer and the elapsed seconds.
  - `DiamWallChallengeHeaders` builds the replay headers `Cookie: c_token=<answer>; c_time=<seconds>`. The replay itself happens once, in the caller (S5.2).
  - `Redactor` learns `c_token` and `c_time` so a solved answer cannot reach Room, a log or an export.
  - Fixtures: trim `.ref/captures/zlib.html` into `fixtures/zlibrary/diamwall_503.html` and `.ref/captures/zlibrary_sk.html` into `fixtures/zlibrary/diamwall_v2.html`, with provenance in `fixtures/zlibrary/README.md`.
- **Out of Scope:**
  - The WebView-assisted challenge path, interactive CAPTCHA and the visible verification screen (§12).
  - Any adapter or HTTP client wiring. The solver stays a pure JVM unit.
- **Acceptance Criteria:**
  - [ ] The solver test reads `diamwall_503.html` and returns the answer the page's own script would set; the expected answer is one independent literal computed once from the fixture, never recomputed in the test.
  - [ ] A fixture with no seed refuses instead of returning a wrong answer.
  - [ ] `diamwall_503.html` classifies as DIAMWALL with `solvable = true`; `diamwall_v2.html` classifies as DIAMWALL with `solvable = false`.
  - [ ] A browser-only 517 response is a CHALLENGE decision sent once; a 503 PoW page is never backed off before the solver sees it.
  - [ ] A 503 with no challenge marker still retries per §3.14, and a Cloudflare 403 still classifies as Cloudflare.
  - [ ] `Redactor` scrubs `c_token=...` and `c_time=...` from a message and from a URL.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.sources.zlibrary.*' --tests 'com.goldrift.librora.core.network.*' --tests 'com.goldrift.librora.core.security.*'`
  - `./gradlew :app:testDebugUnitTest`

### - [x] Step S5.2: Z-Library adapter (`step-s5-2-zlibrary-adapter`)

- **Goal:** Z-Library search, book page and file link resolve over the SLUM mirrors, using the 503 solve.
- **In Scope:**
  - `ZLibraryParser` (one file) for the search page, the book page and the file link.
  - `ZLibrarySourceAdapter` with capabilities SEARCH, DETAIL and DOWNLOAD.
  - Search: the query path and the pagination form come from the captured page, not from invention. Cards (`z-bookcard`) yield id, book URL, download attribute, title, author, language, year, extension and size. Items are provisional (`HashType.NONE`, `sourceRef` = book id) because no MD5 is published.
  - Detail: parse the book page for the fields the fixture actually carries; a page that is not a book page refuses.
  - `resolveDownload`: the card `download` attribute when the item carries one, otherwise the book page's file link. Every link is revalidated: HTTPS, port 443, no userinfo, host inside the current Z-Library mirror set.
  - Solver hook: at most one 503 solve per request; a second challenge stays `Blocked`. A browser-only mirror is skipped without a solve and the next mirror is tried.
  - `SlumZLibraryMirrorSource` over `MirrorService.ZLIBRARY`, applying the user's order and disabled set the way LibGen does.
  - Source health: success records `parserVersion`; `Blocked` records BLOCKED with a redacted `lastError`; zero items from a non-empty page records DEGRADED.
  - `ZLibraryModule` binds the adapter into `Set<SourceAdapter>`, so `SourceRegistry` reports three adapters.
  - Fixtures: trimmed `fixtures/zlibrary/search.html` and `fixtures/zlibrary/book.html`.
- **Out of Scope:**
  - The search orchestrator and search UI (S6), download engine changes (S5.3), Anna's Archive and WeLib (§12).
- **Acceptance Criteria:**
  - [ ] The search fixture parses to items with known-good literals: title, author, year, format, size in bytes, and the provisional content key `EBOOK:SOURCE:ZLIBRARY:<book id>`.
  - [ ] The book fixture parses to a detail with the fields the page carries; a search page handed to `detail` refuses.
  - [ ] `resolveDownload` returns the card link when present and the book-page link when the card has none, both HTTPS on the mirror host.
  - [ ] A foreign host, a non-443 URL or a URL with userinfo is refused before the engine sees it.
  - [ ] A 503 PoW page is solved once and the replay carries `c_token` and `c_time`; a second challenge returns `SourceResult.Blocked` and writes `SourceHealth.BLOCKED`.
  - [ ] A browser-only DiamWall mirror is skipped with no solve attempt and the next mirror is tried.
  - [ ] Search with every mirror refused returns `Refused`, never `Empty`.
  - [ ] No cookie, answer or `c_token`/`c_time` value appears in a persisted field.
  - [ ] `assembleDebug` resolves the Hilt multibinding with three adapters.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.sources.zlibrary.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S5.3: Ebook source download wiring (`step-s5-3-source-download-wiring`)

- **Goal:** A scraped ebook's resolved link reaches the existing download engine, and an expired link is re-resolved at most twice.
- **In Scope:**
  - `SourceDownloadRequestSource` for HTTP jobs: read the job's asset, its primary `AssetSource`, find the adapter in `SourceRegistry`, call `resolveDownload`, and map `Resolved(Download)` to a `DownloadRequest` whose name comes from `LibraryFilename.create` (hash suffix mandatory).
  - One `DownloadRequestSource` that dispatches on `job.kind`: TORBOX to `TorBoxDownloadRequestSource`, HTTP to the source-backed one.
  - `SourceDownloadLinkRefresher`: re-runs `resolveDownload` for an HTTP job, at most twice per run per §3.7. TorBox keeps `TorBoxDownloadLinkRefresher`.
  - `expectedSize` from the asset when it is known.
  - Failure mapping: Blocked, RateLimited, Refused and Error become a FAILED job with a user-safe message passed through `Redactor`, the way the TorBox source already does.
  - `DownloadModule` provides exactly one `DownloadRequestSource` and one `DownloadLinkRefresher`.
  - Tests use the LibGen adapter as the second consumer, so the seam is proven generic instead of Z-Library-shaped.
- **Out of Scope:**
  - The Downloads screen (S7), starting a download from UI (S6.4), verification and merge changes.
- **Acceptance Criteria:**
  - [ ] An HTTP job for a LibGen item and an HTTP job for a Z-Library item both produce a request with a resolved link and a hash-suffixed filename.
  - [ ] A refused link fails the job with a redacted message, and no link or query string lands in `DownloadJob.errorMessage`.
  - [ ] An expired link triggers exactly one refresh; a second failure fails the job; a TorBox job never calls the source refresher.
  - [ ] A job whose asset has no primary `AssetSource` fails cleanly instead of retrying forever.
  - [ ] TorBox request and refresh behaviour is unchanged and the existing tests pass.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.download.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

## Phase 2 — S6: Unified search

### - [x] Step S6.1: Search fan-out and streaming (`step-s6-1-search-fanout`)

- **Goal:** Every enabled source is queried in parallel and partial results reach the caller as they arrive.
- **In Scope:**
  - `domain/search/SearchOrchestrator` fans out to `SourceRegistry.enabled()` under `supervisorScope` and emits `SearchEvent`: SourceStarted, SourceItems, SourceFailed with a typed reason, SourceDone, AllDone.
  - Per-source timeout of 10 seconds: the child is cancelled and a failure event emitted, and the other sources continue.
  - Global concurrency 4 and per-host concurrency 2 as a separate gate in front of adapter calls, not folded into `HostRateLimiter`.
  - Collector cancellation cancels every child.
  - `SourceResult` mapping: Empty becomes SourceDone with no items; Blocked, RateLimited, Refused and Error each become a SourceFailed with its own reason.
- **Out of Scope:**
  - Merging and provenance (S6.2), cache and filters (S6.3), UI (S6.4).
- **Acceptance Criteria:**
  - [ ] A slow fake source proves partial items are emitted before the slow source finishes.
  - [ ] A source that hangs past 10 seconds emits a failure event and its siblings still complete.
  - [ ] No more than 4 adapter calls run at once, and no more than 2 for one host.
  - [ ] Blocked, RateLimited, Refused, Error and Empty produce distinct events; none becomes an empty success list.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.domain.search.*'`
  - `./gradlew :app:testDebugUnitTest`

### - [x] Step S6.2: Merge, provenance and pagination (`step-s6-2-search-merge`)

- **Goal:** One result per contentKey, with every source occurrence kept and exactly one primary.
- **In Scope:**
  - In-memory merge keyed by `contentKey`; each result carries every source occurrence (source id, source ref, page URL, format, size).
  - Exactly one primary per result, chosen deterministically: a canonical hash beats a provisional key, otherwise the enabled-source order decides. A later arrival never displaces the primary.
  - Provisional and canonical keys never merge. An ebook and an audiobook never merge, even with the same title and author.
  - A new page appends into the same key set without duplicating, and re-merging page 1 changes nothing.
- **Out of Scope:**
  - Room writes, fuzzy "also available as audiobook" suggestions, tag movement.
- **Acceptance Criteria:**
  - [ ] Two adapters returning the same MD5 produce one result with two occurrences and one primary.
  - [ ] A provisional Z-Library item and a LibGen item with the same title and author stay two results.
  - [ ] An ebook and an audiobook with the same title and author stay two results.
  - [ ] Page 2 adds only keys page 1 did not have.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.domain.search.*'`
  - `./gradlew :app:testDebugUnitTest`

### - [x] Step S6.3: Cache, filters and degraded detection (`step-s6-3-search-cache`)

- **Goal:** Repeated searches cost nothing for ten minutes, filters reach the sources that support them, and a silent source is reported as degraded.
- **In Scope:**
  - A 10-minute in-memory cache keyed by query plus filters plus the enabled source set, with an injectable clock. No disk cache, no Room rows.
  - A filter model (media type, format, language, year, source) applied as source parameters where the adapter supports them and client-side otherwise.
  - A manual Refresh bypasses the cache and replaces the entries.
  - A source returning zero items from a non-empty page is recorded DEGRADED through `SourceStateRepository`.
- **Out of Scope:**
  - Persisted search history, UI (S6.4).
- **Acceptance Criteria:**
  - [ ] A second identical search inside 10 minutes makes no adapter call; after expiry it does.
  - [ ] A different filter or source set misses the cache.
  - [ ] A filter is never claimed to be sent to a source that does not support it.
  - [ ] Zero items from a non-empty page writes DEGRADED; a genuinely empty result does not.
  - [ ] No search result row is written to Room.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.domain.search.*'`
  - `./gradlew :app:testDebugUnitTest`

### - [x] Step S6.4: Search screen and add to library (`step-s6-4-search-screen`)

- **Goal:** A user searches from the app, sees partial results with provenance, and adds one to the library.
- **In Scope:**
  - `ui/search/SearchScreen` and its ViewModel: query field, enabled-source chips, streamed partial results, provenance and "also on" badges, per-source status (blocked, refused, rate limited, failed), pagination, and a visible Refresh instead of pull-to-refresh.
  - An e-ink variant of the same screen: no animation, no ripple, static status text, high contrast.
  - The scaffold Home content is replaced by the search entry and existing navigation keeps working.
  - `domain/library/AddToLibrary`: one `AssetMergeRepository.insertOrMerge` call, then either `DownloadController.start` or a REMOTE asset. A refusal returns a visible message and writes nothing.
  - A blocked source shows as blocked with a retry action. No verification screen appears, because the WebView path is deferred (§12).
- **Out of Scope:**
  - The result detail screen and the library screen (S8), the Downloads screen and the TorBox file picker (S7).
- **Acceptance Criteria:**
  - [ ] ViewModel state tests prove partial results, per-source statuses and pagination state.
  - [ ] Adding a fresh result writes exactly one Work, one Asset and one primary AssetSource; adding a second result with the same hash merges instead of duplicating.
  - [ ] Adding a LibGen ebook enqueues an HTTP job; adding an audiobook with no TorBox key leaves a REMOTE asset and offers the magnet.
  - [ ] The e-ink variant uses the same composable with static progress and no animated modifiers, and the existing e-ink tests pass.
  - [ ] Manual on device: search a title, watch partial results arrive, add one, see it queued.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.domain.*' --tests 'com.goldrift.librora.ui.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

## Phase 3 — S7: Downloads screen

The engine already exists: `DownloadController` (start, pause, cancel, retry, resume, `observeJobs`), the `dataSync` service with `onTimeout`, `TorBoxJobManager.poll`/`selectFile`, and startup reconciliation. What is missing is the screen and the service wiring: nothing in `main` calls `DownloadService.start`, so a queued job never runs until this phase. The Downloads screen is the primary control surface (§3.7); notifications stay secondary and unchanged.

Decisions from planning this phase: a bottom bar with Search, Downloads and Library (Library arrives in S8); the SAF folder picker lands here, not in onboarding (S10); periodic WorkManager reconciliation is deferred to S11 and is out of scope below.

### - [x] Step S7.1: Downloads state and service wiring (`step-s7-1-downloads-state-wiring`)

- **Goal:** Job state reaches a ViewModel as grouped, titled rows, and starting a download actually starts the foreground service.
- **In Scope:**
  - `ui/downloads/DownloadsViewModel` combines `DownloadController.observeJobs()` with a new `AssetDao.observeAll()` flow and `WorkDao.observeAll()`, joining each job to its asset and Work title.
  - Grouping: Active holds QUEUED, RESOLVING, TORBOX_CREATING, TORBOX_DOWNLOADING, READY, DEVICE_DOWNLOADING, VERIFYING and PAUSED, oldest `createdAt` first. Failed holds FAILED, newest `updatedAt` first. Finished holds COMPLETE and CANCELLED, newest `updatedAt` first.
  - A pure phase-text mapping for all eleven states, plus SELECTION_REQUIRED (PAUSED with `errorCode = TORBOX_SELECTION_REQUIRED`) reading as choose a file. A TorBox-queued row shows the queued count and limit from `torboxActiveDownloads`/`torboxActiveLimit` when present. FAILED rows carry the already-redacted `errorMessage`.
  - Speed, computed in the ViewModel from successive emissions of `bytesDownloaded` for device-download rows only, over a window of at least 1 second, with an injectable clock. It resets on pause or state change and never goes negative. TorBox rows show percent, not speed.
  - `DownloadController.clearFinished()` deletes COMPLETE and CANCELLED job rows only. Assets, files and every other job state are untouched.
  - A `DownloadServiceStarter` seam (`start(jobId: String?): Boolean`) bound to `DownloadService.start` with the application context, so ViewModel tests see the calls without Android. Returns false when the platform refuses the start.
  - Start sites: Search adds a result and the outcome is `Queued`, the ViewModel calls the starter. Downloads Resume/Retry call the controller action, then the starter with the job id. Pause and Cancel from the screen call the controller only. Opening the Downloads screen never auto-starts anything.
  - Folder gate: every start first checks `StorageFolder` (tree URI present and accessible). Without an accessible folder the starter is not called, the job stays QUEUED or PAUSED, and the row state reports that no folder is set. Search adds queue exactly as today in that case.
  - `POST_NOTIFICATIONS` is requested at the first user-initiated download start (Search add or a Downloads action), never at app launch. The request itself is UI work in S7.2; S7.1 pins the no-start-without-folder and start-on-Queued behavior.
- **Out of Scope:**
  - The Downloads screen itself and the bottom bar (S7.2), the TorBox file picker (S7.3), WorkManager (S11), notification redesign, any engine or TorBox pipeline change.
- **Acceptance Criteria:**
  - [ ] With an accessible folder, a Search add that queues calls the starter exactly once; a Remote (magnet-only) or Refused add never calls it. With no accessible folder, the starter is never called and the job stays queued.
  - [ ] Resume on a PAUSED job and Retry on a FAILED job each update the row and call the starter with that job id; Pause and Cancel never call the starter.
  - [ ] Rows carry the Work title from the join, land in the three groups in the pinned orders, and a SELECTION_REQUIRED row is labelled as file choice, not plain Paused.
  - [ ] A fake flow emitting two known byte counts at known times yields the expected speed literal; a paused or unchanged row reports no speed.
  - [ ] `clearFinished()` removes COMPLETE and CANCELLED rows and leaves FAILED, PAUSED and all assets untouched, proven against a real in-memory database.
  - [ ] A starter refusal (false) leaves the job QUEUED or PAUSED with Resume still offered, never FAILED.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.downloads.*' --tests 'com.goldrift.librora.data.download.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S7.2: Downloads screen, bottom bar and folder picker (`step-s7-2-downloads-screen`)

- **Goal:** A user sees every job, controls it, and can pick the library folder when none is set.
- **In Scope:**
  - `ui/downloads/DownloadsScreen` and its ViewModel state from S7.1: three sections (Active, Failed, Finished), each row showing Work title, format and size, phase text, whole-percent progress when the total is known (downloaded bytes only when it is not), speed in normal mode, and the redacted error message on FAILED rows.
  - Controls per state: Pause on running states, Resume on PAUSED (except SELECTION_REQUIRED), Retry on FAILED, Cancel on every state except COMPLETE and CANCELLED behind a confirm dialog (cancel drops the `.part` bytes), file choice on SELECTION_REQUIRED rows (the tap target is wired in S7.3). Clear finished is a button on the Finished section and calls `clearFinished()` with no confirm, since it deletes job rows only.
  - Bottom bar in `LibroraNavHost`: NavigationBar with Search, Downloads and Library as top-level destinations (single-top, back stack pops to the start destination, state restored on return). The bar shows on those three routes only, not on Settings. Library is a placeholder empty state under `ui/library` that S8 replaces; it says the library is empty and that added books appear there, nothing more.
  - Folder picker: when no folder is set or the grant is gone, Downloads shows a Choose library folder action (OpenDocumentTree). A result goes through `StorageFolder.remember`; a refusal shows a message and stores nothing. The banner also appears when access is lost mid-list. Resume/Retry with no accessible folder opens the picker instead of starting, per the S7.1 gate.
  - `POST_NOTIFICATIONS` is requested at the first download start from this screen and from the Search add path. Denial changes nothing on this screen; every control keeps working without notifications.
  - E-ink branch in the same composable, following the SearchScreen pattern: static whole-percent text, no determinate bar, no speed, no ripple, no animated modifiers, simple dialogs only, 56dp targets. Updates are deduplicated per whole percent so a downloading row does not recompose per chunk.
  - Empty state with no jobs: a short explanation that downloads started from Search appear here.
- **Out of Scope:**
  - The Library screen beyond the placeholder (S8), the TorBox file picker UI (S7.3), Settings rework including a storage-folder row there (S10), a downloads badge on the tab, notification changes.
- **Acceptance Criteria:**
  - [ ] ViewModel and presentation tests pin the per-state control set, the cancel confirm copy, phase/progress text (known and unknown totals), and the SELECTION_REQUIRED row offering file choice instead of Resume.
  - [ ] Tab tests or state tests prove the three destinations switch, Settings still pushes from Search, and the bar is absent on Settings.
  - [ ] The e-ink branch renders static percent text with no animated modifiers and no speed, and the existing e-ink tests still pass.
  - [ ] A refused folder grant stores no URI and shows a message; a granted pick clears the banner and enables Resume.
  - [ ] Manual on device: add a LibGen ebook in Search, watch it progress in Downloads, pause and resume it, cancel another behind the confirm, fail one in airplane mode and retry it, then clear finished.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.downloads.*' --tests 'com.goldrift.librora.ui.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [ ] Step S7.3: TorBox file picker (`step-s7-3-torbox-file-picker`)

- **Goal:** A multi-file audiobook torrent waits on the Downloads screen, the user picks one audio file, and the device download starts.
- **In Scope:**
  - Tapping a SELECTION_REQUIRED row re-reads the torrent through `TorBoxJobManager.poll(jobId)`, which re-derives the fresh `TorBoxFileSelection`. A poll that returns Ready (single audio file left) or Failed is handled as those outcomes, not as a picker.
  - `ui/downloads/TorBoxFilePicker`: a dialog in normal mode, a full-screen page in e-ink (no bottom sheet). It lists each candidate's name and size from `TorBoxFileSelection.candidates` only. Sample, cover and text files never appear; that filtering already lives in `TorBoxFileSelection` and is not redone here.
  - Picking a candidate calls `TorBoxJobManager.selectFile(jobId, fileId, selection)`. A Ready outcome passes the S7.1 folder gate and then starts the service with that job id, so the runner takes the device-download path. A Failed outcome shows the row's redacted message and refreshes the list.
  - Closing the picker without a choice leaves the job PAUSED with SELECTION_REQUIRED, unchanged.
  - No picker ever appears for a single-audio-file torrent; `TorBoxJobManager` already auto-selects it.
- **Out of Scope:**
  - Download-all-as-zip and chapter extraction (v2, §3.8), any change to TorBox polling or selection rules, Library-side picking (S8).
- **Acceptance Criteria:**
  - [ ] A fake TorBox returning a multi-file selection shows every audio candidate with name and size, and no sample or cover file, and picking the second candidate calls `selectFile` with that id and selection.
  - [ ] A Ready pick calls the starter once with the job id when the folder is accessible, and never when it is not.
  - [ ] A Failed pick surfaces the redacted message and leaves the job retryable from its row; closing the picker writes nothing.
  - [ ] The e-ink picker is a full-screen page with static text and 56dp targets, and the normal-mode picker is a dialog over the same state.
  - [ ] Manual on device with a TorBox key: add a multi-file AudiobookBay item, wait for the choose-a-file row in Downloads, pick the main audio file, and watch the device download start. On e-ink hardware the picker opens full-screen.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.downloads.*' --tests 'com.goldrift.librora.data.torbox.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

## Phase 4 and later

Contracts are expanded into the format above just before each phase starts. Until then these are scope outlines.

- [ ] **S8 — Library.** Import, tags, sort and filter, open, export and delete, plus the result detail screen that S6.4 leaves out.
- [ ] **S9 — E-ink completion.** Device detection and the screenshot pass, closing the gaps the earlier screens leave.
- [ ] **S10 — Settings, source health, backup and the in-app updater.** §3.11, §3.12 and the encrypted export/import container, plus the onboarding steps beyond legal and e-ink (folder, TorBox key, source toggles).
- [ ] **S11 — Hardening.** Redaction proof across every persisted field, `allowBackup=false`, TLS, SSRF, legal notices, failure handling (§3.13), and the periodic WorkManager reconciler deferred from S7 (15-minute minimum, reconcile only, never starts the foreground service).
- [ ] **S12 — Device matrix and contract tests.** §5 fixtures, engine tests, UI tests and the manual matrix.
- [ ] **S13 — Release.** §3.15 workflow, `latest.json`, checksums, GitHub release and Obtainium instructions.

## 1. What this app is

A native Android client that searches three sources now, downloads ebook and audiobook files, and keeps a local library. It does not read or play the files; it opens them in the user's chosen external app. It does not host content, run a server, or require an account.

App name: Librora. Application id: com.goldrift.librora.

Sources:

| Source | Kind | Transport | Credentials |
| --- | --- | --- | --- |
| Anna's Archive | Ebooks | HTML scrape, DDoS-Guard | None (deferred, §12) |
| Library Genesis | Ebooks | HTML scrape, direct get.php | None |
| Z-Library | Ebooks | HTML scrape, DiamWall PoW | None (anonymous limits) |
| WeLib | Ebooks | HTML scrape, Cloudflare | None (deferred, §12) |
| AudiobookBay | Audiobooks | HTML scrape, magnet/info hash | None |

TorBox is the only credentialed service. It is used only to turn an AudiobookBay magnet into a download. If no TorBox API key is set, the app copies the magnet or opens an external torrent client.

## 2. Settled decisions

| Decision | Choice |
| --- | --- |
| Identity | Librora, com.goldrift.librora |
| Distribution | GitHub Releases plus Obtainium plus the in-app updater; no Play Store, no F-Droid |
| Updates | latest.json manifest; one universal APK; SHA-256 and size checked in-app; PackageInstaller with system signer check |
| Android floor | minSdk 26, targetSdk 36, no Google Play Services |
| v1 scope | Download plus library only; no built-in reader or audio player |
| Data model | Work to Asset to AssetSource; mediaType on Asset |
| Storage | SAF library folder plus app-private staging |
| TorBox | Port SignalBooks pipeline semantics |
| E-ink | Full profile, manual plus automatic detection |
| Secrets | Keystore-encrypted, redacted, excluded from backups |
| AudiobookBay | Full search plus detail plus local magnet |
| Sources | LibGen, Z-Library and AudiobookBay now; Anna's Archive and WeLib deferred (§12) |
| Challenges | Native DiamWall 503 PoW now; the WebView-assisted path is deferred with Anna's Archive and WeLib (§12) |
| Search | Unified All, parallel fan-out, merge by media type and hash |
| Background work | Foreground dataSync service plus WorkManager reconciliation; no 30-second WorkManager polling |
| Stack | Single module, package-by-feature, Hilt, Room, OkHttp, Jsoup, Coil, DataStore, Navigation Compose, Material3 1.5.0 |
| Metadata | Source metadata plus optional cached OpenLibrary enrichment |
| ABB host | Primary audiobookbay.lu, configurable base URL, host allowlist |
| Backup | Local encrypted export and import |
| Source health | Capability flags, health screen, fixture tests |
| Credentials | None for Anna's Archive or Z-Library; TorBox API key only |
| TorBox auth | Authorization Bearer for API calls; token query parameter for requestdl; API key stored encrypted |
| TorBox multi-file | Show file list, pick one audio file; zip deferred to v2 |
| Library | Tags plus sort/filter plus imported state |
| Search cache | 10-minute in-memory only |
| E-ink detection | Manufacturer/model allowlist plus manual override |
| Localization | English strings externalized, ready for translation later |
| Import | SAF import on first run and from Settings |

## 3. Architecture

### 3.1 Module and package shape

Single Gradle module, package by feature, to keep solo iteration fast. Split into modules only after the source adapters and download engine stabilise.

Packages:

- core/model — Work, Asset, SourceRef, DownloadJob, enums
- core/database — Room entities, DAOs, migrations
- core/network — OkHttp client, host rate limiter, retry policy, user agent
- core/security — Tink/Keystore token store, redaction, backup crypto
- core/design — Material3 theme, e-ink theme, motion scheme, indication
- core/updater — GitHub release check, APK verification, installer
- data/sources — SourceAdapter, registry, mirror catalogue, health
- data/sources/annas — Anna's Archive adapter and parser
- data/sources/libgen — LibGen adapter and parser
- data/sources/zlibrary — Z-Library adapter and parser
- data/sources/welib — WeLib adapter and parser
- data/sources/abb — AudiobookBay adapter and parser
- data/torbox — TorBox client, job manager, file selection
- data/download — download engine, SAF writer, resume, verification
- domain/search — SearchOrchestrator, merge, dedupe, filters
- domain/library — import, tags, sort, filter, export
- ui/search, ui/library, ui/downloads, ui/settings, ui/sources, ui/onboarding
- ui/eink — e-ink detection and components

Dependency injection: Hilt. Coroutines and Flow throughout. No LiveData. No GMS.

### 3.2 Data model

Work is the bibliographic identity. Asset is a concrete file or torrent. Media types never merge.

**Work**

- id: TEXT PRIMARY KEY, UUID
- title, sortTitle, author, narrator
- description, coverUrl, language, year, publisher
- metadataJson, metadataSource
- createdAt, updatedAt

**Asset**

- id: TEXT PRIMARY KEY, UUID
- workId: TEXT NOT NULL, foreign key
- mediaType: TEXT, EBOOK or AUDIOBOOK
- format: TEXT, EPUB, PDF, M4B, MP3, M4A, FLAC, OPUS, OGG, WAV, AAC; ZIP is deferred to v2
- canonicalHashType: TEXT, MD5 or BTIH or NONE
- canonicalHashValue: TEXT
- contentKey: TEXT UNIQUE, mediaType plus canonical hash, or mediaType plus provisional source key; for a multi-file torrent also include the selected TorBox file id
- fileMd5: TEXT, computed after download for integrity and reconciliation
- fileSha256: TEXT, optional
- sizeBytes, durationSeconds, bitrate
- localUri: TEXT, SAF document URI
- localState: TEXT, REMOTE, QUEUED, DOWNLOADING, READY, FAILED, MISSING
- createdAt, updatedAt

**AssetSource**

One row per source occurrence of an Asset. This is what makes "merged by hash, with provenance" representable.

- id: TEXT PRIMARY KEY, UUID
- assetId: TEXT NOT NULL, foreign key, cascade delete
- sourceId: TEXT, ANNAS, LIBGEN, ZLIBRARY, WELIB, ABB
- sourceRef: TEXT, md5, Z-Library id, or info hash
- sourceUrl: TEXT, the page URL, never a presigned download URL
- hashType: TEXT, MD5 or BTIH or NONE
- hashValue: TEXT
- isPrimary: INTEGER, exactly one per asset
- firstSeenAt, lastSeenAt
- UNIQUE(assetId, sourceId, sourceRef)

**DownloadJob**

- id, assetId, kind (HTTP or TORBOX)
- state: QUEUED, RESOLVING, TORBOX_CREATING, TORBOX_DOWNLOADING, READY, DEVICE_DOWNLOADING, VERIFYING, COMPLETE, PAUSED, FAILED, CANCELLED
- progress, bytesDownloaded, bytesTotal
- errorCode, errorMessage (redacted), attempts, nextAttemptAt
- torboxTorrentId, torboxFileId (one file; zip is deferred to v2)
- etag, lastModified, resumeByte
- createdAt, updatedAt

**Other tables**

- Tag and WorkTag for collections
- SourceState: sourceId, enabled, health, lastError, lastSuccess, parserVersion
- SearchHistory: query, filters, lastUsedAt
- Settings in DataStore, not Room

**Dedup and merge rules**

- contentKey is the Asset identity: mediaType:MD5:<md5>, or mediaType:BTIH:<infohash> for a single-file audiobook, or mediaType:BTIH:<infohash>:<fileId> when one file is selected from a multi-file torrent. A provisional key is mediaType:SOURCE:<source>:<ref> and exists only until a canonical hash is available.
- One Asset per contentKey. Source occurrences live in AssetSource; the search and library UI merge by contentKey and show every AssetSource row as an "also on" chip.
- Merge transaction: if a canonical contentKey already exists, insert the new AssetSource row onto that Asset with isPrimary=0, retain the existing primary, move tags, and delete the provisional Asset in one Room transaction. If both sides already have a DownloadJob, keep the more advanced one (READY or COMPLETE beats queued; otherwise the newer) and cancel the other. Never update a UNIQUE contentKey into a value that already exists.
- Z-Library has no md5 on search pages, so it starts with a provisional key. After download, compute the file MD5, set fileMd5, and reconcile: if an Asset with the MD5 key exists, fold the AssetSource into it and delete the provisional Asset; otherwise promote the provisional Asset by writing the canonical contentKey.
- Audiobook promotion: an ABB asset starts as mediaType:BTIH:<infohash> from search/detail. When TorBox lists the files and the user selects one, keep that key for a single-file torrent; for a multi-file torrent promote to mediaType:BTIH:<infohash>:<fileId>, folding into an existing key if present. S3 has no TorBox yet, so the asset stays on the torrent-level key until selection.
- BTIH is not a file hash: it identifies the torrent metainfo. Audiobooks keep BTIH as the torrent-level canonical identity, with the selected file id when needed, and use the TorBox file size plus a format sniff plus the computed fileMd5 for integrity. Never claim the BTIH verifies the downloaded bytes.
- Never merge an ebook and an audiobook. If title and author strongly match, show an explicit "also available as audiobook" link, never a silent merge.
- Fuzzy matching only suggests; it never writes a merge.
- Filename: Author - Title (Year) [hash8].ext. Sanitize, cap at 180 characters, add a numeric suffix on collision. The hash suffix is mandatory; this is the fix for OpenlibExtended's Title.format collision.

### 3.3 Source adapter contract

Each source implements one interface. Parsers live in one file per source so a DOM change is a one-file fix.

Capabilities: SEARCH, DETAIL, DOWNLOAD, TORRENT, CHALLENGE_WEBVIEW.

Result type is a sealed class: Success(items, page), Empty, Blocked(challenge), RateLimited(retryAfter), Refused(reason), Error(cause). The UI can then show "blocked, verify" instead of "no results".

Every adapter returns provenance: source id, source URL, hash, format, size, cover, language, year. The orchestrator never invents metadata.

### 3.4 Mirror catalogue

Port the OpenlibExtended SLUM catalogue:

- Fetch open-slum.org/annas.html, libgen.html, zlibrary.html and other.html.
- Parse cards for URL, host, status, protection vendor, HTTP status and latency.
- Cache 10 minutes; persist the last good list; throttle a failed fetch to 30 seconds; keep the previous list when one service fails.
- Order by protection difficulty, then status, then latency. Never return a DOWN mirror.
- Validate every URL before fetching: HTTPS only, no userinfo, standard port, and a DNS result that is not private, loopback or link-local. Revalidate every redirect with followRedirects(false).
- User can enable/disable and reorder mirrors per service.
- AudiobookBay is not on SLUM; it uses the configured base URL and a strict host allowlist.

The only hardcoded monitor is open-slum.org. No source host is hardcoded except the ABB primary.

### 3.5 Search pipeline

SearchOrchestrator runs enabled sources in parallel with supervisorScope:

- Per-source timeout 10 seconds.
- Global concurrency 4; per-host concurrency 2.
- Stream events: SourceStarted, SourceItems, SourceFailed, SourceDone.
- Show partial results as they arrive; do not wait for the slowest source.
- Merge by contentKey; build one in-memory AssetSource per source occurrence and keep exactly one primary source. Room rows are written only when the user adds a result to the library or starts a download.
- Paginate per source; merge new pages into the same contentKey set so page boundaries do not duplicate.
- Filters: media type, format, language, year, source. Map each filter to the source's own parameters.
- Cache 10 minutes in memory, keyed by query plus filters plus source. No disk cache of search results.
- A source that returns zero items from a non-empty page is marked degraded, not "no results".

This deliberately replaces OpenlibExtended's first-hit waterfall, which made cross-source dedup mostly dead and hid results from later sources.

### 3.6 Challenge handling

A shared ResponseClassifier runs before any retry, for search and downloads, in this order:

1. 403, 429 or 503 plus a ChallengeDetector match -> challenge path (solver or visible verification).
2. Retry-After header -> host cooldown for exactly that time.
3. 429, 5xx, timeout or truncated body -> jittered exponential backoff, base 500 ms, cap 60 seconds, five attempts.
4. Any other 4xx -> permanent; move to the next mirror or fail with the source's own reason.
5. 2xx -> success.

No adapter or download path reclassifies a response on its own. The ChallengeDetector checks the cf-mitigated header, title markers, DDoS-Guard markers and DiamWall markers, and only treats 403, 429 and 503 as soft challenge candidates.

Strategies by source:

- Anna's Archive: DDoS-Guard. HTTPS only; never cleartext. If blocked, run a headless WebView, capture the rendered HTML, cache it for 10 minutes, and parse. If an interactive CAPTCHA appears, show the visible verification screen. Never replay cookies into OkHttp.
- WeLib: Cloudflare. Same WebView path. Without a usable solver, report the source as blocked.
- Z-Library: two distinct DiamWall tiers. The 503 tier is native: read the seed, brute-force the SHA1 answer, set c_token and c_time, reload, retry once. The v2/513 tier is browser-only (307 self-redirect plus iframe/chl): use the WebView fallback or mark that mirror blocked and experimental. Never mix the two recipes.
- LibGen: no challenge path.

WebView rules: one challenge at a time; per-host single-flight; 5-second queue wait; visible fallback on e-ink with a large high-contrast button; no cookie logging; clear the WebView cookie jar after a solve and disable third-party cookies; cache HTML only, never credentials or cookies.

Deferred: the WebView-assisted path, the visible verification screen and the two DDoS-Guard and Cloudflare sources. Anna's Archive and WeLib are out of the current scope (§12). Z-Library's native 503 tier is implemented; its browser-only tier reports blocked and experimental.

### 3.7 Download engine

A foreground service of type dataSync owns active downloads. It is user-initiated. On targetSdk 35+ Android enforces a shared 6 h / 24 h dataSync quota, calls Service.onTimeout() at the limit, and can throw ForegroundServiceStartNotAllowedException for further starts; BOOT_COMPLETED cannot start it. The Downloads screen, not the notification, is the primary control surface. WorkManager is only for 15-minute-or-longer reconciliation, cleanup and retry scheduling; it is never used for 30-second TorBox polling. If the quota is exhausted, persist state and let the user resume from the Downloads screen. On Android 14+, consider a user-initiated data-transfer job for very large audiobooks.

Manifest permissions: INTERNET, FOREGROUND_SERVICE, FOREGROUND_SERVICE_DATA_SYNC, POST_NOTIFICATIONS (runtime), WAKE_LOCK; REQUEST_INSTALL_PACKAGES for the updater. If notifications are denied, download controls still work from the Downloads screen.

HTTP path:

- Stream to an app-private .part file with OkHttp.
- Resume with Range; handle 416 as complete; handle a 200 response by truncating and restarting.
- Verification is per path. Ebooks: size plus MD5 or SHA-256 when the source provides one. Audiobooks/TorBox: size from the TorBox file list plus a magic-byte/format sniff; BTIH is never treated as a file hash. After any download, compute and store fileMd5 for integrity; run the 3.2 reconciliation only when the contentKey is still provisional.
- Write order: write the SAF document, commit the Room asset and job in one transaction, on Room failure delete the just-written SAF document, and only then delete the .part file. If the SAF write fails, keep the .part file and retry. A startup reconciliation removes orphan SAF documents and phantom rows by contentKey.
- If a file with the same contentKey already exists, link it instead of downloading again.

Concurrency and retry:

- Two device downloads at once; one per host.
- Use the ResponseClassifier from 3.6. Challenge first, then Retry-After, then jittered backoff. A 403 or 404 is permanent only after the ChallengeDetector says it is not a challenge.
- Signed links expire: Z-Library and WeLib re-resolve from the book page; TorBox requests a fresh link. Two refresh rounds maximum.
- Single-flight per contentKey; no two jobs for the same asset.
- Wi-Fi-only option; free-space check before starting; pause, cancel and retry from the Downloads screen and, when notifications are allowed, the notification.
- On app restart, reconcile jobs; resume or mark failed; never leave an orphan .part file.
- Handle Service.onTimeout() and the FGS quota explicitly: persist progress, stop the service, and offer Resume in the Downloads screen.

SAF rules:

- Persist the tree URI with takePersistableUriPermission.
- Sanitize names, reject path traversal, enforce the extension.
- If a file with the same contentKey exists, link it instead of downloading again.
- If the user revokes the folder, mark assets missing and prompt to choose a new folder.

### 3.8 TorBox pipeline

This is a direct port of SignalBooks' proven semantics, with Android plumbing.

Client:

- Base URL: <https://api.torbox.app/v1/api>
- Auth: Authorization Bearer for every API call; requestdl also needs the token query parameter.
- Envelope: success, error, detail, data.

Add: POST /torrents/createtorrent with a form-encoded magnet= body (application/x-www-form-urlencoded), matching SignalBooks; this is not multipart. Read torrent_id, hash, queued_id, current_active_downloads, active_limit. A queued_id means the account is at its slot limit; show "queued n/m" and poll, do not retry create.

List: GET /torrents/mylist?limit=100&offset=N&bypass_cache=true&files=true. States include downloading, uploading, stalled, paused, completed, cached, metaDL and checkingResumeData. done means download_finished or cached. failed means state starts with error or stalled.

Link: GET /torrents/requestdl?token=KEY&torrent_id=N&file_id=N, with Bearer too. The link opens for about 3 hours; request it only when the device download is about to start. Treat the returned presigned URL as a secret: never persist it, never log it, never put it in a backup. zip_link is deferred to v2.

Cleanup: POST /torrents/controltorrent with torrent_id and operation delete for dead jobs. Failed torrents are deleted so they stop holding a slot.

Dedupe: keep a persisted BTIH -> torrent_id/state cache so a create does not walk every mylist page. Use find_by_hash as the reconciliation path when the cache is cold. Reuse a completed or cached torrent; never reuse a failed one; delete a failed torrent before re-adding, and invalidate its cache entry on delete or failure.

Polling: 30 seconds only while the foreground service is active, exponential backoff to 2 minutes, bypass_cache=true. WorkManager only performs 15-minute-or-longer reconciliation, never 30-second polling. A cached torrent is delivered on the first poll. Stop on done or failed. Update the notification with discrete percentage steps; e-ink shows text, not a spinner.

File selection: read files, default to audio extensions (m4b, mp3, m4a, flac, opus, ogg, wav, aac), show name and size. v1 downloads exactly one selected audio file through one file_id. "Download all as zip" is deferred to v2 because a zip cannot be opened by an external reader/player and would require extraction semantics the v1 library does not have. Never silently pick a sample, cover or text file.

Budget: createtorrent is limited to 60 per hour per token. A persisted local counter is best-effort and can be ahead of or behind the account because the limit is per token, not per install; 429 and 402 are authoritative. Queue the next create and handle both with a clear message.

No token: hide the TorBox download action and offer copy magnet or open external torrent client. This must work without any credential.

### 3.9 AudiobookBay

Base: <https://audiobookbay.lu>. Allowlist: audiobookbay.lu and <www.audiobookbay.lu>. A configurable base URL may replace it, but the host allowlist still applies. Refuse cross-host redirects; do not send cookies.

Search: fetch the search page and parse result cards; support pagination. The exact query path and selectors must be captured in fixtures before implementation. If the search page changes, the source health screen reports it.

Detail: /abss/<slug>/ or the /audio-books/<slug>/ alias. Title from h1[itemprop=name] or div.postTitle h1. Authors from span.author. Info Hash from the td row whose label is "Info Hash". The hash is 40 hex characters and is public; no login is needed.

Magnet: magnet:?xt=urn:btih:<hash>&dn=<url-encoded title>. Build it locally. This is the correction from SignalBooks: no account, no cookie, no magnet button.

If a page has no info hash, report a source-specific error; do not invent one. If TorBox is not configured, copy the magnet or open an external client.

### 3.10 E-ink mode

Modes: Off, On, Auto. Auto uses a manufacturer/model allowlist (Onyx/Boox, Meebook, Hisense, Dasung) plus a manual override and an always-on switch. No refresh-rate probing.

Theme:

- Pure white background, pure black text, high-contrast 1 dp borders.
- No dynamic color, no elevation, no shadows, no blur, no alpha fades.
- One accent: black, or a single dark gray for secondary text.
- Dark status bar icons on white (isAppearanceLightStatusBars = true); no transparency.

Motion:

- A zero-duration MotionScheme.
- No animate*AsState, AnimatedVisibility, Crossfade or animated navigation.
- Explicit None enter/exit transitions on the NavHost; Compose Navigation animations are not governed by the Material MotionScheme.
- A no-op Indication instead of ripple.
- Verify before S0 that Material3 1.5.0 actually exposes the MotionScheme, the no-ripple Indication replacement, and per-component elevation overrides the e-ink profile assumes.
- Static progress: update on whole percentages, no indeterminate spinner. Use text such as "42 percent" when moving.
- No pull-to-refresh; a visible Refresh button instead.
- No bottom-sheet spring; use simple dialogs or full-screen pages.

Content:

- Grayscale covers through a ColorMatrix saturation filter in Coil.
- High-contrast placeholders and icons; avoid thin line icons.
- Larger body text, generous line height, 56 dp tap targets.
- Batch UI updates; avoid continuous recomposition while downloading.
- WebView verification screen in high contrast with a large button.

Tests: screenshot tests for both themes; a device pass on Boox (Android 11 and 13 or 16), Meebook and a normal phone.

### 3.11 Settings

- TorBox API key: masked, test connection, clear; the only secret.
- Sources: enable/disable, health, last error, mirror list with enable/order/refresh, ABB base URL.
- Downloads: concurrency 1 to 3, Wi-Fi-only, notifications, storage folder, clear completed.
- E-ink: auto/on/off, always-on switch, grayscale covers.
- Appearance: light/dark/system, dynamic color (off in e-ink), accent.
- Updates: check now, automatic daily check, download and install; latest.json is the stable channel.
- Backup: export encrypted, import, include or exclude files.
- About: version, licenses, source credits, legal notice.
- Advanced: timeouts, retry counts, redacted logs, clear search cache.

### 3.12 In-app updater

Port the InstaDM updater pattern, simplified for one universal APK.

Manifest:

- Fixed URL: <https://github.com/GoldRift/Librora/releases/latest/download/latest.json>
- Shape: version, versionCode, notes, apk {url, size, sha256}. A single apk object, because Librora ships one universal APK; no ABI split.
- Reject anything except an https URL on github.com/GoldRift/Librora/releases/download/, a positive size, and a sha256 of exactly 64 hex characters. Drop a malformed entry; never repair it.
- versionCode is MAJOR *10000 + MINOR* 100 + PATCH, the same formula as InstaDM, with MINOR and PATCH each below 100. Reject a tag that would collide or move backwards.
- latest.json and the GitHub release body use the same signature-stripped notes; never let the release page show base64 signature lines.
- Use a dedicated OkHttp client for the updater, allowlisting github.com and the release-asset CDN. Do not reuse the scraper host allowlist, or the 302 to objects.githubusercontent.com breaks updates.

State:

- Check at most once a day in the foreground; a manual check bypasses the interval.
- Persist the pending manifest so a restart inside the same day does not forget it.
- Persist the badge-seen versionCode; hide the badge once the user has seen that update.
- Only a release build with package com.goldrift.librora and the non-debuggable flag can self-update. Debug and demo builds show "updates are not supported".
- Never offer a versionCode at or below the installed code. PackageInstaller would reject it, and a legitimately signed older APK is a downgrade vector.
- A failed automatic check keeps the last known pending update; a manual check shows the failure.

Install:

- Stream the APK straight into a PackageInstaller session; the bytes are never a second copy on disk.
- Check HTTP success, content length equal to the manifest size, and SHA-256 of the streamed bytes equal to the manifest digest. Abandon the session on any mismatch.
- The system installer is the authority on package id and signer. It refuses an APK signed by a different key, so the manifest cannot substitute another app.
- Request REQUEST_INSTALL_PACKAGES and open ACTION_MANAGE_UNKNOWN_APP_SOURCES when the permission is missing.
- Use a mutable PendingIntent for the install result on API 31+. Handle STATUS_PENDING_USER_ACTION by launching the system confirmation; surface other statuses as a failure.
- Never install silently; the system confirmation is always shown.
- In e-ink mode, replace the animated progress with static percentage text.

Update UI:

- Dialog with version, size, notes (scrollable), progress, install, and cancel.
- If install permission is missing, the primary action opens the settings page.
- Keep Obtainium working as an alternative; document both.

### 3.13 Security and privacy

- Only the TorBox API key is stored; encrypt it with Tink or Android Keystore AES-GCM.
- Set android:allowBackup="false" for every API level, not just dataExtractionRules on 31+. The independent in-app encrypted export is the only backup path.
- Never log the API key, cookies, Authorization headers, presigned requestdl URLs or any URL containing token or key. Treat a presigned URL as a secret even when the literal word token is absent.
- Apply the same redaction before persisting: AssetSource.sourceUrl holds only the page URL, DownloadJob.errorMessage is scrubbed, and backup/log export runs the same filter.
- Clear the WebView cookie jar after a challenge solve; do not rely on the app's cookie store as storage. A test must prove a simulated failure leaves no token or presigned URL in Room or in an export.
- No analytics, crash reporting, ads or telemetry.
- TLS only; no cleartext. Standard TLS, no pinning for scraped sites.
- SSRF guard: allowlist hosts for ABB and mirrors; refuse redirects to other hosts; never fetch an arbitrary user URL.
- Sanitize filenames; when v2 adds zip extraction, guard it against zip-slip.
- WebView only for challenge pages, never for arbitrary browsing.
- Encrypted backup: AES-GCM with a user passphrase, PBKDF2-HMAC-SHA256 with at least 600,000 iterations, and a container carrying format version, salt, 12-byte IV, AAD and GCM tag. Restore by contentKey with explicit conflict rules; files are excluded by default, and the TorBox API key is never included.
- Legal notice on first run: no content is hosted, sources are third-party, the user is responsible for what they download and for local law.

### 3.14 Rate limiting

- Per-host token bucket: 1 request per second with burst 2; SLUM 0.2 per second; TorBox API 1 per second; ABB 0.5 per second.
- Global concurrency 4; per-host 2.
- Precedence is the ResponseClassifier: challenge first, Retry-After second, 429/5xx jitter third, other 4xx last.
- Retry-After (seconds or HTTP date) wins over the 60-second cooldown and the backoff cap.
- 429 cools the host for 60 seconds when no Retry-After is present.
- 403 goes to the ChallengeDetector first; only a non-challenge 403 is permanent.
- 5xx retries with jitter; other 4xx fails.
- TorBox createtorrent: the local 60/hour counter is best-effort; 429/402 is authoritative; the BTIH cache avoids a full mylist walk per create.
- Downloads: 2 device downloads, 1 per host, 1 TorBox poll at a time.
- Single-flight per URL and contentKey.

### 3.15 Release pipeline

Port InstaDM's release workflow, minus the ABI splits and Go/NDK steps. Librora builds one universal APK.

Trigger:

- Push a v* tag.
- workflow_dispatch with a MAJOR.MINOR.PATCH version input and a publish boolean.

Version:

- Validate MAJOR.MINOR.PATCH and require minor < 100 and patch < 100 so versionCode cannot collide.
- versionCode = major *10000 + minor* 100 + patch; assert it is strictly greater than the previous release's versionCode.
- Tag v<version>; the release body and latest.json notes both come from the annotated tag with the signature block stripped.

Build:

- JDK 21, Android SDK 36, build tools 36.
- Restore the release keystore from secrets: LIBRORA_KEYSTORE_BASE64, LIBRORA_KEYSTORE_PASSWORD, LIBRORA_KEY_ALIAS, LIBRORA_KEY_PASSWORD.
- Fail early if any secret is missing.
- Build one universal release APK with the versionCode and versionName Gradle properties.
- Run the JVM unit tests.

Verify:

- apksigner verify --min-sdk-version 26.
- zipalign -c -P 16 4.
- aapt2 dump badging must show the expected versionCode and versionName.
- Skip native-code and ABI assertions; the APK is universal.

Publish:

- Generate SHA256SUMS for the APK.
- Create or update the GitHub Release with the APK and SHA256SUMS.
- Generate latest.json with version, versionCode, notes, and apk {url, size, sha256}.
- Upload latest.json last, so the manifest never advertises an APK that is not there yet.
- Dry-run builds upload artifacts without publishing.

Checksum rules:

- latest.json sha256 is the in-app authority.
- SHA256SUMS is the manual authority.
- The APK is uploaded before latest.json; never the reverse.

## 4. UI map

- Onboarding: legal notice, storage folder, TorBox API key (skippable), e-ink choice, source toggles.
- Home/Search: search field, source chips, media type filter, results with provenance badges and "also on" chips.
- Result detail: metadata, source links, available assets, size, format, "download" or "add to library".
- Downloads: active, queued, paused, failed; progress, speed, pause/cancel/retry; TorBox phase text.
- Library: grid/list, tags, filters, sort, imported state, open/export/delete.
- Sources: health, mirrors, enable/order, test.
- Settings: as above.
- E-ink variants of every screen: static, high contrast, no motion.

## 5. Testing

Fixtures:

- LibGen table layouts (li and legacy)
- Z-Library search cards, book page, DiamWall 503 page and browser-only v2 page
- AudiobookBay search and detail pages, including the /audio-books alias
- SLUM service pages, including hostile private-IP and loopback hosts
- Anna's Archive and WeLib pages travel with their deferred sources (§12)

Contract tests:

- TorBox create: normal, queued, cached, failed, malformed, 429, 402; assert application/x-www-form-urlencoded and the magnet form field
- mylist pagination and bypass_cache; find_by_hash reuse for completed, cached and failed; BTIH cache hit and invalidation
- requestdl single file; token and presigned URL never logged or persisted
- controltorrent delete
- latest.json parse: valid, malformed, non-https, foreign host, bad sha256 length, zero or negative versionCode, minor or patch at 100, downgrade
- PackageInstaller statuses: pending user action, success, failure; size mismatch; sha256 mismatch; wrong signer or package id
- ABB detail parser, magnet builder, /audio-books alias
- SSRF: allowlist, redirect refusal, private, loopback and link-local rejection

Engine tests:

- Resume, 416, truncated body, 429 backoff, 403 challenge versus permanent, 503 challenge versus 5xx
- SAF write succeeds then Room transaction fails; Room commit then SAF document deleted or revoked; startup orphan cleanup
- Checksum mismatch, cancel and restart, revoked SAF permission
- Dedup merge transaction: same md5 across sources, Z-Library provisional to md5 fold, audiobook BTIH to BTIH:fileId promotion, primary-source retention, job collision, ebook versus audiobook, filename collision
- Backup export, wipe and import round-trip, including SAF URI semantics after reinstall
- DiamWall 503 deterministic solve; the browser-only tier is marked blocked and experimental
- Search merge and pagination dedup

UI tests:

- E-ink and normal screenshot tests
- No-animation assertions in e-ink; static progress
- Library filters, tags, import
- Notification-denied downloads still controllable from the Downloads screen
- FGS quota exhausted path shows Resume

Manual matrix:

- Boox Android 11, 13 and 16; Meebook; a normal phone; an API 26 emulator
- No GMS, airplane mode, slow network, storage full, revoked SAF, expired TorBox link, invalid API key, TorBox at limit, ABB domain down, Z-Library browser-only mirror
- FGS 6 h timeout, notifications denied, old System WebView on Boox Android 11

## 6. Risks and mitigations

| Risk | Mitigation |
| --- | --- |
| Source DOM changes | One parser file per source, fixtures, source health screen, fast releases |
| Bot protection changes | WebView fallback, per-source experimental flag, visible verification |
| Legal or DMCA pressure | No content hosted, legal notice, no server, respond to notices, GitHub release only |
| TorBox API changes | Contract tests, pinned shapes, clear errors, no silent fallback |
| Android background kills | Foreground service, WorkManager, OEM battery guidance for Boox |
| dataSync FGS quota | 6 h / 24 h limit, onTimeout persistence, Downloads-screen controls, WorkManager only for 15-minute-or-longer reconciliation |
| e-ink WebView is slow or old | Simple verification page, large controls, timeouts; treat gated sources as experimental when System WebView is too old |
| Multi-file audiobook | v1 downloads one selected audio file; zip and chapter extraction deferred to v2 |
| Mirror list SSRF | HTTPS only, reject private/loopback/link-local hosts, revalidate every redirect, separate updater client |
| Version code collision | Reject minor or patch at 100 and assert versionCode increases |
| In-app updater risk | SHA-256 and size checks while streaming, system signer/package enforcement, no silent install |
| SAF performance on large audiobooks | Streaming, resume, free-space check, test 500 MB+ files |
| No Anna's key | Slow downloads only; state this in the UI |
| Z-Library anonymous limit | Show the mirror's refusal; no workaround |
| Torrent legality | User responsibility notice; no bundled content |

## 7. Milestones

M0: skeleton, theme, e-ink toggle, navigation, legal notice.

M1: Room, DataStore, Keystore, Work/Asset schema, source framework, SLUM catalogue.

M2: LibGen and AudiobookBay adapters; ABB search, detail, magnet builder; no TorBox yet.

M3: TorBox pipeline, foreground download service, SAF writer, resume and verification.

M4: Z-Library adapter and the native DiamWall 503 solver; ebook download request source and link refresher. Anna's Archive and WeLib deferred (§12).

M5: unified search, merge, provenance, filters, pagination, in-memory cache.

M6: library, import, tags, sort/filter, open/export/delete.

M7: settings, source health, backup, in-app updater.

M8: security hardening, redaction, device matrix, e-ink screenshots, release.

## 8. Definition of done

- A user can search the enabled sources, see partial results as they arrive, and open a result from any of them.
- A LibGen ebook downloads directly, resumes and verifies.
- A Z-Library ebook downloads after the native DiamWall 503 solve, or reports blocked for the browser-only tier, or shows the mirror's refusal.
- Anna's Archive and WeLib are deferred: no step claims them (§12).
- An AudiobookBay result on a fresh install with no TorBox API key offers copy magnet or open external client.
- With a valid TorBox API key, the same result is created on TorBox with a form-encoded magnet, polled, linked, one selected audio file downloaded to the SAF folder, verified by size/format/fileMd5, and added to the library.
- The same audiobook is not created twice on TorBox; a failed torrent is deleted and a cached one is reused; a cold BTIH cache falls back to find_by_hash.
- The library merges by contentKey, folds the Z-Library provisional asset into an existing md5 asset when the hash is known, never merges ebook and audiobook, and files carry a hash suffix.
- E-ink mode has no animation, no ripple, no elevation, grayscale covers, static progress and a high-contrast WebView.
- The TorBox API key never appears in logs, backups or a stored URL.
- The in-app updater reads latest.json, checks size and SHA-256 while streaming into PackageInstaller, and lets the system reject a wrong signer or package id.
- The release workflow publishes the APK, SHA256SUMS and latest.json in that order, with latest.json last.
- The app builds as com.goldrift.librora and works on a Boox device without Google Play Services.

## 9. Lessons applied from OpenlibExtended, SignalBooks and InstaDM

From OpenlibExtended:

- A source adapter interface keeps five scrapers from turning into five copies of the same code.
- Mirror discovery belongs in one catalogue, not in every adapter.
- First-hit search hides results and makes cross-source dedup meaningless; this app fans out in parallel.
- Dedup must key on the file hash, not the title. Z-Library's id is not an md5; treat it as provisional until a hash exists.
- File names without a hash collide. This app always suffixes the hash.
- A flat Book model cannot represent one work with EPUB, PDF and M4B assets.
- Plaintext keys plus URL logging plus backups leak secrets. This app stores one API key in the Keystore and redacts everything.
- Per-mirror retries without pacing can burst. This app has a per-host bucket, Retry-After and jitter.
- Challenge cookies are not auth and cannot be replayed through a plain HTTP client. This app reuses the WebView-rendered HTML.

From SignalBooks:

- AudiobookBay's info hash is public; no account is needed.
- Build the magnet locally with the title as dn.
- Find by hash before creating a TorBox torrent; never reuse a failed one.
- Poll mylist with bypass_cache and files; cached torrents deliver on the first poll.
- Request the download link only when needed; it expires in about 3 hours.
- Delete dead torrents so they stop holding a slot.
- Handle queued_id and active limits explicitly.
- Use saved HTML fixtures for the fragile ABB parser.
- Refuse redirects and keep a host allowlist.

From InstaDM:

- A fixed latest.json asset is a simpler update channel than the GitHub API: no rate limit, no token, no ETag.
- versionCode from MAJOR.MINOR.PATCH (major *10000 + minor* 100 + patch) is predictable and easy to verify.
- Stream the APK into PackageInstaller, hash the same bytes, and let the system enforce package id and signer.
- Check content length against the manifest before trusting the stream.
- Persist the pending manifest and the badge-seen versionCode so a restart does not lose the update.
- Upload latest.json last, after the APK and SHA256SUMS, so the manifest never points at a missing file.
- Restrict self-update to the release package and a non-debuggable build; debug builds cannot install over themselves.
- Skip ABI splits for Librora; one universal APK keeps the manifest and installer simple.

From the design review:

- One Asset per contentKey needs a separate AssetSource table; a single sourceId on Asset cannot represent a merge.
- BTIH identifies torrent metainfo, not file bytes; never call it a file checksum.
- WorkManager's 15-minute floor cannot power 30-second TorBox polling; polling belongs to the foreground service.
- 403 and 503 need one shared classification order, or challenge handling and retries disagree.
- "Download all as zip" is not a v1 feature; one selected audio file keeps the library and external-player contract intact.
- The SLUM list is untrusted input; validate it for SSRF instead of treating it as an allowlist.
- versionCode arithmetic needs minor and patch below 100, or releases collide.
- allowBackup=false is required on every API level, not only dataExtractionRules on 31+.

## 10. Open items

- Exact AudiobookBay search path and selectors: capture fixtures before coding.
- TorBox requestdl behaviour with only Bearer auth: keep the token query parameter until verified.
- Confirm Material3 1.5.0 exposes the MotionScheme, no-ripple Indication and elevation overrides the e-ink profile relies on.
- Measure the 6 h dataSync quota on real devices and confirm the dataSync choice; consider the Android 14+ user-initiated transfer job only for very large audiobooks.
- Enumerate the contentKey restore conflict rules for the encrypted backup; the container fields are defined in 3.13.
- Zip of multi-file audiobooks and chapter extraction are deferred to v2.
- Whether to ship a debug "source inspector" screen for parser development.
- Generate the Librora signing keystore and add the four LIBRORA_* GitHub secrets before the first release.
- Z-Library anonymous download page: the captures hold the card `download` attribute and the book-page link but no live `/dl` response. Capture a real one before S5.2 closes, or state in the parser that both link forms are accepted.
- Z-Library search path and pagination form come from the Wayback capture; confirm them against a live 503-tier mirror during S5.2 and record the result in the fixture README.

## 11. Review resolution

An independent review found one blocker and seven high-severity issues. All are resolved in this revision:

- Blocker: contentKey UNIQUE plus a single sourceId could not represent a merge. Fixed with the AssetSource table and the explicit merge/fold transaction in 3.2.
- High: no expected file hash for Z-Library and BTIH mistaken for a file hash. Fixed with fileMd5 backfill and per-path verification in 3.2 and 3.7.
- High: TorBox create described as multipart. Fixed to form-encoded in 3.8.
- High: dataSync FGS quota and 30-second WorkManager polling. Fixed with permissions, onTimeout, Downloads-screen controls and 15-minute reconciliation in 3.7 and 3.8.
- High: contradictory 403/503 handling. Fixed with one ResponseClassifier in 3.6, 3.7 and 3.14.
- High: cleartext instruction and mixed DiamWall tiers. Fixed in 3.6.
- High: secrets could reach persisted fields and backups. Fixed with allowBackup=false, persisted-field redaction, WebView cookie clearing and presigned-URL secrecy in 3.13.
- High: zip multi-file delivery conflicted with the data model and v1 scope. Fixed by downloading one selected file in v1 and deferring zip to v2 in 3.2, 3.8 and 10.
- Medium: SAF/Room atomicity, SLUM SSRF, versionCode collisions, updater manifest host and downgrade, test gaps, TorBox dedup cost and DoD over-commit are fixed in 3.4, 3.7, 3.12, 3.15, 5 and 8.

Follow-up verification: **approve**. S0 and S1 are go. Six follow-up inconsistencies are fixed in place: fileMd5 scope for audiobooks, BTIH-to-BTIH:fileId promotion, primary-source and job collision rules, in-memory search rows, the dataSync open item, and the backup open item.

## 12. Deferred

Anna's Archive and WeLib, and the WebView-assisted challenge path, are out of the current scope. Everything else in §3 still describes them so the design does not have to be redone later.

What is deferred:

- Anna's Archive and WeLib adapters, one parser file each, plus their fixtures. Their search pages carry metadata; a download also needs the item page parsed for the file link.
- The WebView-assisted challenge path: a `ChallengePageFetcher` seam behind Android WebView, the visible verification Activity, the 10-minute HTML cache, per-host single-flight, the 5-second queue wait and the cookie-jar clearing rules in §3.6.
- The DDoS-Guard and Cloudflare tiers, which are the only reason that path exists today.
- The Z-Library DiamWall browser-only tier. It needs the WebView path, so those mirrors report blocked and experimental. The native 503 tier does not depend on it.

Until a step implements them:

- `SourceRegistry` reports LibGen, Z-Library and AudiobookBay.
- The app calls itself a three-source client in the UI, the README and the release notes, not five.
- No step, acceptance criterion or DoD bullet claims an Anna's Archive or WeLib download.
- A challenge that needs a browser is reported as blocked with a retry, never as no results.
