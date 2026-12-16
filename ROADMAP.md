# Librora — Android ebook and audiobook downloader

## Steps

- [x] S0 — Scaffold the app, design system and e-ink foundation
- [x] S1 — Build the data layer: Room, DataStore, Keystore and the Work/Asset model
- [x] S2 — Build the source adapter framework and the open-slum.org mirror catalogue
- [x] S3 — Implement LibGen and AudiobookBay adapters (no bot gates)
- [x] S4 — Implement the TorBox pipeline and the foreground download service
- [x] S5 — Z-Library, the native DiamWall solver and the ebook download path (contracts below)
- [x] S6 — Unified search: fan-out, merge, provenance, pagination and the Search screen (contracts below)
- [x] S7 — Build the Downloads screen: progress, controls and resume (contracts below)
- [x] S8 — Build the library (nothing left of it: wrapped into the Downloads tab, see §2 Tabs)
- [x] S9 — Complete the e-ink profile (manual On/Off, no detection) and add screenshot tests
- [x] S10 — Build settings, source health, backup (since removed) and the in-app APK updater
- [x] S11 — Extension-based sources: QuickJS runtime, signed repos and JS ports of LibGen, Z-Library and AudiobookBay; delete the Kotlin adapters and SLUM
- [x] S12 — Harden security, privacy, legal notices and failure handling
- [x] S13 — Test the device matrix, fixtures, TorBox contracts and e-ink screens
- [ ] S14 — Add the release CI, latest.json and checksums; release on GitHub with Obtainium instructions

Anna's Archive and WeLib are deferred. See §12.

## Conventions & Verification

- **Base branch:** `main`. One branch per step (`step-<id>-<slug>`), nothing committed to `main` directly.
- **Unit tests:** `./gradlew :app:testDebugUnitTest` (first run about 2 minutes).
- **One class or package:** `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.sources.zlibrary.*'`
- **Build check** after DI, manifest, resource or dependency changes: `./gradlew :app:assembleDebug`
- **Red before green:** the failing test lands before the production code, at a public seam.
- **Fixtures:** committed under `app/src/test/resources/fixtures/<source>/` with provenance in that folder's `README.md`. `.ref/` is git-excluded; only trimmed fixtures are committed from it.
- **Screenshot goldens:** `./gradlew :app:recordRoborazziDebug` re-records them; `./gradlew :app:verifyRoborazziDebug` verifies (from S9.2).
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
  - `SourceDownloadRequestSource` for HTTP jobs: read the job's asset, its primary `AssetSource`, find the adapter in `SourceRegistry`, call `resolveDownload`, and map `Resolved(Download)` to a `DownloadRequest` whose name comes from `LibraryFilename.forDownload`: the source file name when the extension supplies one, else `Author - Title (Year).ext`.
  - One `DownloadRequestSource` that dispatches on `job.kind`: TORBOX to `TorBoxDownloadRequestSource`, HTTP to the source-backed one.
  - `SourceDownloadLinkRefresher`: re-runs `resolveDownload` for an HTTP job, at most twice per run per §3.7. TorBox keeps `TorBoxDownloadLinkRefresher`.
  - `expectedSize` from the asset when it is known.
  - Failure mapping: Blocked, RateLimited, Refused and Error become a FAILED job with a user-safe message passed through `Redactor`, the way the TorBox source already does.
  - `DownloadModule` provides exactly one `DownloadRequestSource` and one `DownloadLinkRefresher`.
  - Tests use the LibGen adapter as the second consumer, so the seam is proven generic instead of Z-Library-shaped.
- **Out of Scope:**
  - The Downloads screen (S7), starting a download from UI (S6.4), verification and merge changes.
- **Acceptance Criteria:**
  - [ ] An HTTP job for a LibGen item and an HTTP job for a Z-Library item both produce a request with a resolved link and a filename from the source name or the Author - Title fallback, never a hash suffix.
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

Decisions from planning this phase: a bottom bar with Search, Downloads and Library, later reduced to Search and Downloads (§2 Tabs); the SAF folder picker lands here, not in onboarding (S10); periodic WorkManager reconciliation is deferred to S12 and is out of scope below.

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
  - The Downloads screen itself and the bottom bar (S7.2), the TorBox file picker (S7.3), WorkManager (S12), notification redesign, any engine or TorBox pipeline change.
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
  - Bottom bar in `LibroraNavHost`: NavigationBar with Search, Downloads and Library as top-level destinations (single-top, back stack pops to the start destination, state restored on return). The bar shows on those top-level routes only, not on Settings. The Library destination was a placeholder here and was dropped later (§2 Tabs).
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

### - [x] Step S7.3: TorBox file picker (`step-s7-3-torbox-file-picker`)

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

## Phase 4 — S8: Library

> **Superseded.** The Library tab, tags, sort/filter, import (picker and folder scan) and the backup steps S10.4/S10.5 were removed when Downloads became the library surface (§2 Tabs, §2 Downloads is the library). What survives from this phase is the book detail screen, covers on detail, Open/Share/Delete and the file actions seam. Room dropped the `tag` and `work_tag` tables in migration 3 to 4. The text below is history, not the current contract.

The Library tab is a placeholder (`ui/library/LibraryScreen.kt`). Room already holds everything it needs: `Work`/`Asset`/`AssetSource`/`Tag`/`WorkTag` and their DAOs exist, `SafeDocumentWriter.delete` and `DocumentProbe` exist, and `AddToLibrary` already writes rows from Search. What is missing is every library operation: list, tags, open, share, delete, import, and the result detail screen S6.4 leaves out.

Decisions from planning this phase: rows are per Work, with one badge per held asset; there are two detail screens (a live Search result detail and a Room-only Library Work detail); export is the share sheet; delete removes the SAF file and the rows; covers shown on the detail screens only come from a copy saved in a `covers/` subfolder of the library folder when the book is added to the library (HTTPS fetch at add time, badge fallback, grayscale in e-ink), so a held book shows its cover offline too; import has two halves, a picker copy-in first and a folder scan that claims files, with the startup reconciler stopping its orphan deletion in the scan step. No schema migration: imported Works carry `metadataSource = "IMPORT"` and no `AssetSource` row. The encrypted backup remains S10.

### - [x] Step S8.1: Library state, tags, delete and file-operation seams (`step-s8-1-library-state`)

- **Goal:** Held books reach a pure UI state with sort, filter and tags, and delete/open/share exist as tested seams before any screen is built.
- **In Scope:**
  - `TagDao` gains `observeAllWorkTags()` / `getAllWorkTags()` returning every `WorkTag` row, so the state builder can join tags for all Works in one flow.
  - `ui/library/LibraryUiState.kt`: a pure `buildLibraryUiState(works, assets, tags, workTags, jobs, sort, mediaType, tagId, query)` in the `buildDownloadsUiState` pattern. One row per Work: title, author, narrator, year, tag names, an `imported` flag (`Work.metadataSource == "IMPORT"`), and one summary per asset (format, `LocalState`, size, has-URI, has-open-job from the joined jobs). Works with no assets never appear.
  - Sorts: TITLE (`sortTitle` then title, case-insensitive, then id), AUTHOR (author case-insensitive with nulls last, then title), YEAR (year ascending with nulls last, then title), RECENT (`Work.createdAt` descending, then title). Filters: media type (a Work matches when any held asset has it), one tag, and free text matching title, author or narrator case-insensitively. All choices are ViewModel state in S8.2; nothing is persisted.
  - A pure asset status mapping for all six `LocalState` values ("Downloaded", "Not downloaded", "Queued", "Downloading", "Failed", "File not found"), following the Downloads phase-text precedent.
  - Tag operations in `domain/library`: get-or-create by name (trimmed; blank is refused and writes nothing; an existing tag matched case-insensitively is reused, so "Fiction" and "fiction" are one tag), assign to a Work (idempotent), remove from a Work. Tag rows are never deleted here. The filter list offers only tags with at least one `WorkTag`.
  - Delete in `domain/library`: `deleteAsset(assetId)` cancels every open job for the asset through `DownloadController.cancel` (which drops the `.part`), deletes the SAF document through `SafeDocumentWriter.delete` when a URI is stored (best effort: a failed document delete still deletes the rows, and the leftover file becomes claimable by the S8.5 scan), then deletes the Asset in a Room transaction (jobs and sources cascade). When that was the Work's last asset, the Work and its `WorkTag` rows go too; `Tag` rows survive. `deleteWork(workId)` applies the same steps to every asset. No TorBox remote call is made for a deleted torrent.
  - File actions seam in `data/download`: `LibraryFileActions` (`open(uri, mimeType): Boolean`, `share(uri, mimeType, title): Boolean`) with an Android implementation using the application context. Open fires `ACTION_VIEW` behind a chooser; Share fires `ACTION_SEND` with a `ClipData` label; both carry `FLAG_GRANT_READ_URI_PERMISSION` and the mime type from `DownloadMimeTypes.of(format)`. Both return false when no app handles the intent.
- **Out of Scope:**
  - The Library and Work detail screens (S8.2), covers and Coil (S8.3), import (S8.4, S8.5), any schema change, tag rename/delete UI.
- **Acceptance Criteria:**
  - [ ] Builder tests with known rows pin the join: one row per Work, asset summaries carry format/state/size, and an `IMPORT` Work is flagged while a search-added Work is not.
  - [ ] Each sort orders a fixture set by a literal expected title list, including null author and null year sorting last and RECENT breaking ties by title.
  - [ ] Media, tag and text filters each include and exclude the expected Works; clearing them restores the full list; a Work with no assets appears under no sort or filter.
  - [ ] Get-or-create with " Fiction " creates one tag named "Fiction"; a second call with "fiction" returns the same id; a blank name writes no row; assign twice keeps one `WorkTag`.
  - [ ] A tag with no `WorkTag` rows is absent from the filter list; removing the last assignment removes it from the list while the `Tag` row remains.
  - [ ] Deleting an asset with an open job cancels that job, calls the document delete with its URI, and removes the Asset, its jobs and its sources; the Work survives while another asset remains.
  - [ ] Deleting the last asset of a Work removes the Work and its `WorkTag` rows and keeps the `Tag` row; `deleteWork` does the same for every asset and file of the Work.
  - [ ] The status mapping returns the six literal labels; `assembleDebug` resolves the new DAO method and seam bindings.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.library.*' --tests 'com.goldrift.librora.domain.library.*' --tests 'com.goldrift.librora.data.download.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S8.2: Library list and Work detail screens (`step-s8-2-library-screens`)

- **Goal:** A user browses held books, filters and sorts them, tags them, and opens, shares or deletes each file from the Work detail.
- **In Scope:**
  - `ui/library/LibraryViewModel` (`@HiltViewModel`, created in `LibroraApp` beside the Search and Downloads ViewModels and passed into `LibroraNavHost`, the S7.2 pattern): combines `WorkDao.observeAll()`, `AssetDao.observeAll()`, `TagDao.observeAll()`, `TagDao.observeAllWorkTags()` and `DownloadController.observeJobs()` through the S8.1 builder, with sort/media/tag/query state kept in memory only. It exposes the tag, delete and file-action operations from S8.1 and the S7.2 folder pattern: `folder.isAccessible()` in state, `onFolderPicked(treeUri)` through `StorageFolder.remember`, and a revision bump after a pick.
  - `LibraryScreen` replaces the placeholder: title bar, a text field (title/author/narrator), media scope chips (All, Ebooks, Audiobooks, the Search pattern), single-select tag chips (All plus used tags), a sort control offering the four S8.1 sorts, and one row per Work (title, author, narrator and year when present, tag names, an "Imported" label for imported Works, and one badge per asset with format and status text). Tapping a row opens the Work detail. The e-ink branch renders the same controls as static rows with 56dp targets, no ripple and no animated modifiers.
  - Empty states stay distinct: no Works at all shows the existing library empty copy, and a filter matching nothing says so and offers no rows.
  - Folder banner: while `StorageFolder.isAccessible()` is false, the list shows a Choose library folder action (OpenDocumentTree at the route level, the Downloads pattern). A refused pick shows a message and stores nothing; a granted pick clears the banner. Open and Share are not offered for an asset whose document no longer exists: the ViewModel checks `DocumentProbe.exists` first and reports "File not found" instead of firing an intent.
  - Work detail route `library/work/{workId}` (bottom bar hidden, like Settings), fed by the nav argument as the source of truth: `LibraryViewModel.setWork(workId)` selects the Work, and an unknown or deleted id renders a "no longer available" state with back. Contents: the metadata the Work carries (description, language, publisher, year, narrator when present), a tags editor (chips with remove, a text field and Add; blank is ignored and a duplicate add is a no-op), and one section per asset with format, size, status text, its `AssetSource` provenance as source labels, and actions: Open on a READY asset with an existing document, Share on the same terms, Copy magnet on a REMOTE BTIH asset (built with `MagnetUri` from the stored info hash and Work title, copied to the clipboard the way Search does), View in Downloads when the asset has an open or failed job (switches to the Downloads tab), and Delete for the asset behind a confirm dialog that names the file deletion. A Delete book action behind the same confirm deletes the whole Work. A false return from `LibraryFileActions` shows "No app can open this file" and changes nothing else.
  - E-ink Work detail is a full-screen static page with simple confirm dialogs only: no bottom sheet, no animation, no ripple, 56dp targets.
  - All new copy goes to `res/values/strings.xml` (§2 localization).
- **Out of Scope:**
  - Covers (S8.3 replaces the detail badge spot), import buttons (wired in S8.4 and S8.5, the S7.3 tap-target precedent: no dead buttons land here), the Search result detail (S8.3), tag rename/delete, grid layout, Settings rows for the folder (S10).
- **Acceptance Criteria:**
  - [ ] ViewModel tests prove sort, media, tag and text changes reshape the emitted rows, and an unknown tag id or blank query behaves as no filter.
  - [ ] Adding a tag by name from the detail state creates and assigns it; adding it again keeps one chip; removing it clears the chip and the filter list entry.
  - [ ] Open on a missing document reports "File not found" and never calls the file-actions seam; a seam returning false reports "No app can open this file" and leaves every row unchanged.
  - [ ] A REMOTE BTIH asset offers Copy magnet with the exact `magnet:?xt=urn:btih:...` string for the fixture hash and title; a READY asset offers no magnet action.
  - [ ] Deleting one asset from a multi-asset Work leaves the Work and its other asset; deleting the last asset (or the whole Work) lands the detail on the unavailable state.
  - [ ] Nav tests prove the Work detail route pushes from the Library row, hides the bottom bar, and pops back to the list; the three top-level routes still switch as before.
  - [ ] The e-ink branches render the same states with static text and no animated modifiers, and the existing e-ink tests still pass.
  - [ ] Manual on device: add an ebook and an audiobook of one title in Search, see one Library row with two badges, open the ebook in a reader, share it, retag the Work, then delete the audiobook asset.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.library.*' --tests 'com.goldrift.librora.ui.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S8.3: Search result detail and detail covers (`step-s8-3-result-detail`)

- **Goal:** Tapping a Search result opens a live detail page that can add the result, and both detail screens show the book cover, with held books reading their copy from the library folder so it works offline.
- **In Scope:**
  - Coil joins the catalog: a `coil` version and `coil-compose` library in `gradle/libs.versions.toml`, wired into `app/build.gradle.kts`. No custom `ImageLoader` beyond Coil defaults.
  - `CoverStore` in `data/download`: persists one cover per URL as a document in a `covers/` subfolder of the user's library folder, named by the SHA-256 hex of the URL plus an image extension from the response content type (jpeg, png, webp, gif; default jpg), behind a fun-interface fetch seam so tests never touch the network. `fetchAndStore(url)` returns the existing document URI without fetching when `covers/` already lists that name; otherwise it streams the HTTPS URL through the shared OkHttp client with a 5 MB cap straight into a new document in `covers/` (creating the subfolder when missing), deleting the partial document on any failure (non-HTTPS URL, oversize, HTTP error, IO error) and returning null. `uriFor(url)` finds the existing document by listing `covers/`, and `deleteFor(url)` removes it. The subfolder name carries no library hash suffix and scans list the folder root only, so covers are invisible to reconciliation and import claiming at every point in this phase.
  - A shared cover composable for the two detail screens: it loads the `covers/` document URI when `CoverStore` has one (the held-book case: no network needed), otherwise the URL only when it parses as HTTPS; anything else, a missing URL or a failed load shows the existing media-type shape badge. In e-ink with the `einkGrayscaleCovers` setting on, the image gets a saturation-0 `ColorMatrix` color filter; otherwise it renders in color. The setting reaches the detail state from `LibroraSettings` in the ViewModels. List rows in Search and Library stay badge-only.
  - Search detail route `search/detail/{contentKey}` with the key URL-encoded as one argument (bottom bar hidden). `SearchViewModel` gains detail state: `openDetail(contentKey)` looks the result up in the current results (an unknown key, including after process death, is the "no longer available" state with back), then fetches `SourceRegistry` detail for the primary occurrence under the same 10 second timeout as search. A `Success` supplies the displayed metadata; Blocked, RateLimited, Refused, Error or timeout fall back to the search item's own metadata with a "details unavailable" note. Identity, occurrences and the add action always stay with the original `SearchResult`, even when the fetched item's key differs.
  - The Search detail screen (`ui/search`): cover, title, author, description, language, publisher and year when present, format and size line, the provenance list (one entry per occurrence with its source label and format/size when known), a source page link per occurrence whose URL is HTTPS (opened in the external browser with `ACTION_VIEW`; non-HTTPS occurrences render no link), Copy magnet when the primary item is BTIH, and the Add action. Add reuses `LibraryAdd`, the folder gate and `DownloadServiceStarter` exactly as `addResult` does today: Queued and Remote(magnet) pop back to the Search list with the existing notice set; Refused stays on the detail with its message. On a Queued or Remote outcome (from the Search list add or this detail), the ViewModel also launches `CoverStore.fetchAndStore` for the primary item's cover URL in its scope, failure silent, so the copy sits in `covers/` before the book download finishes (no accessible folder at add time just skips it; the detail retry covers that case); a Refused add fetches nothing. Opening the Library Work detail retries that fetch once per URL per ViewModel instance when `covers/` has no document for it yet.
  - Tapping a Search result card opens the detail in both modes; the Add button keeps its own click and does not also open the detail.
  - The Library Work detail from S8.2 swaps its badge spot for the same cover composable fed by `Work.coverUrl` and its `covers/` document, so a held book shows its cover with no network. Deleting a whole Work also deletes its cover document (best effort, after the S8.2 delete succeeds); deleting one asset of a surviving Work keeps it. Imported Works (no cover URL) keep the badge.
- **Out of Scope:**
  - Covers on list rows, cover extraction from EPUB/audio files, OpenLibrary enrichment, any change to adapters or `AddToLibrary`, Settings cover controls (S10).
- **Acceptance Criteria:**
  - [ ] ViewModel tests: `openDetail` for a known key fetches the fake adapter's richer detail and the state shows its literal description/publisher; a Blocked fake and a hanging fake (past the timeout) both fall back to the search item's literal metadata with the unavailable note, and Add still targets the original result.
  - [ ] A fetched item whose contentKey differs from the search result does not change what Add writes: the fake `LibraryAdd` receives the original `SearchResult` for that contentKey.
  - [ ] An unknown key renders the unavailable state and offers back; encoded keys containing colons round-trip through the route.
  - [ ] Cover presentation tests pin the URL rule: an `https://` URL loads, `http://`, blank and malformed values fall back to the badge, and grayscale is on only when e-ink and the setting are both on.
  - [ ] CoverStore tests with a fake fetcher and document store pin the literal `covers/<sha256 of the fixture URL>.jpg` name, the short-circuit (a second `fetchAndStore` makes no fetch call), non-HTTPS and oversize refusals leaving no document, a mid-stream failure deleting the partial document, and `uriFor`/`deleteFor` matching by name.
  - [ ] Add from the detail with an accessible folder calls the starter once and lands on the list notice; with no folder it never starts the service; a no-key audiobook shows the magnet notice on the list, and Copy magnet on the detail copies the exact magnet string.
  - [ ] Source links list only the HTTPS occurrence URLs from a fixture result with one HTTP and one HTTPS occurrence.
  - [ ] Manual on device: tap a LibGen result, watch the detail load, add it, land back on the list with the Added notice; on the Library Work detail, confirm the cover shows in color on a phone and in grayscale with e-ink on, then enable airplane mode and confirm the same cover still shows from `covers/` in the library folder (check with a file manager that the subfolder sits beside the book file).
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.search.*' --tests 'com.goldrift.librora.ui.library.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S8.4: Import files by picker (`step-s8-4-import-picker`)

- **Goal:** A user picks book and audio files outside the app and they land in the library folder as READY assets, hashed and deduplicated.
- **In Scope:**
  - `LibraryFilename.parse(name)` in `core/model`: strips the extension, then reads an optional trailing `[hash8]` fragment with optional `(n)` collision counter, an optional `(Year)` before it, and an optional `Author - ` prefix before the title. Returns author, title, year, hash fragment and extension, or null when the title is blank or the extension is empty. A name that does not match the pattern still parses with the whole stem as the title.
  - Extension mapping in the importer, the inverse of `DownloadMimeTypes`: epub and pdf are ebooks; m4b, m4a, mp3, flac, opus, ogg, wav and aac are audiobooks. Every other extension (zip included) is refused for that file and named in the report.
  - A picked-document seam in `data/download`: `PickedDocuments` with `displayName(uri): String?` (via `OpenableColumns.DISPLAY_NAME`) and `open(uri): InputStream?` (via the content resolver), Android implementation beside `AndroidStorageFolder`.
  - `LibraryImporter` in `domain/library`: copies the picked stream into an app-private temp file while computing the MD5 and byte count in the same pass, then derives `ContentKey.md5(mediaType, md5)`. If that key exists and its asset is READY with a document that `DocumentProbe.exists` confirms, the outcome is AlreadyHeld and nothing is copied to the folder. If the key exists but the asset is not live, the temp file is written through `SafeDocumentWriter` with a `LibraryFilename.create` name and the existing asset is updated in one transaction (localUri, READY, size, fileMd5); outcome Linked. Otherwise the temp file is written the same way, then a Work (`metadataSource = "IMPORT"`, parsed fields) and a READY Asset are inserted in one transaction with no `AssetSource` row; outcome Imported. A SAF write failure is Refused with the writer's redacted message; a Room failure after a successful SAF write deletes the just-written document and is Refused; a stream that cannot be opened or fails mid-copy is Refused. The temp file is deleted on every outcome. The write order mirrors the download engine: document first, Room second, cleanup deletions last.
  - `LibraryViewModel.importUris(uris)` behind a narrow seam the ViewModel tests fake: files are processed in pick order, state shows importing with the current count, and the finished report lists each file name with its outcome (Imported, Linked, Already in library, or the refusal reason) until dismissed. The Library list gains an Import files button (multiple-pick launcher for the supported mime types at the route level), shown only while the folder is accessible; the e-ink branch shows the same button and a plain static report.
- **Out of Scope:**
  - Folder scanning and any reconciler change (S8.5), metadata editing before insert, subfolder picking, cover extraction, starting any download service.
- **Acceptance Criteria:**
  - [ ] Importer tests on known bytes: a picked epub named in Librora form imports with the literal author, title and year parsed, a READY asset whose URI is the fake writer's, size equal to the byte count, and contentKey `EBOOK:MD5:<literal MD5 of the fixture bytes>`.
  - [ ] The same bytes under a plain name import with the whole stem as the title and no author or year; a name with only an extension is refused and writes nothing.
  - [ ] Picking the same bytes twice: the second import is AlreadyHeld, the writer's `write` is never called for it, and exactly one Work and one Asset exist.
  - [ ] Importing bytes whose MD5 matches a held REMOTE asset returns Linked: the same asset id gains the writer URI, READY state and size, and no new Work is created.
  - [ ] A `.zip` pick, a null stream and a stream throwing mid-copy are each Refused with the file named, leave zero new rows, and delete their temp files (the temp factory's files are all gone after every outcome).
  - [ ] A fake writer failure writes no Room rows and surfaces the writer's redacted message in the outcome.
  - [ ] ViewModel tests pin the report: a three-file pick (imported, already held, refused) renders the three literal outcome lines in pick order and clears on dismiss.
  - [ ] Manual on device: pick an EPUB from outside the library folder, find it READY in the Library and open it in a reader; pick it again and read "Already in library".
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.domain.library.*' --tests 'com.goldrift.librora.ui.library.*' --tests 'com.goldrift.librora.core.model.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S8.5: Import from folder scan and the reconciler change (`step-s8-5-import-scan`)

- **Goal:** Files dropped into the library folder in Librora naming are claimed into the library on demand, and startup reconciliation stops deleting them first.
- **In Scope:**
  - `DocumentProbe` gains `listCandidates(): List<FolderCandidate>` (uri, display name, size bytes) with a default empty implementation; `AndroidSafeDocumentWriter` implements it over the tree-root child query it already uses, keeping every file regardless of name. Unreadable or revoked folder lists nothing.
  - `DownloadReconciler` loses the orphan-document deletion pass and the `removedDocuments` field from `ReconcileReport`: startup deletes no document, suffix-carrying or not. Missing-asset marking, phantom-job failure and interrupted-job resume are unchanged. The reconciler tests that pinned deletion are rewritten to pin that documents survive, and a second pass still reports no changes.
  - Claiming reuses the S8.4 importer core with two differences: the document is already in the folder, so no copy happens (`SafeDocumentWriter.write` is never called), and identity comes from the computed MD5 of the contents, never from the filename: a bracketed number in an external name (for example a source id) is not a hash fragment and never refuses a valid file. Candidates are the probe list minus documents already referenced by an asset, compared by document id the way the reconciler compared them. Files are claimed in name order. Outcomes are the S8.4 set: Imported inserts Work (`IMPORT`) and READY Asset pointing at the candidate URI with no `AssetSource` row; Linked updates a non-live existing asset to the candidate URI; AlreadyHeld (READY live asset under the same contentKey at a different URI) leaves the file untouched and is reported by name.
  - The Library shows Import from folder only while the folder is accessible and at least one unreferenced candidate exists. Tapping it claims sequentially with static progress (current file name and done/total counts, the e-ink form included), then shows the same outcome report as the picker. Claimed files are referenced afterwards, so a second scan does not list them; already-held files stay listed for the next scan.
- **Out of Scope:**
  - Automatic claiming at startup or on tab open, recursive subfolder scans, deleting mismatched files, any other reconciler behavior change.
- **Acceptance Criteria:**
  - [ ] Reconciler tests: an unreferenced suffix-carrying document survives `reconcile()` (the fake writer's `delete` is never called), the report carries no removed count, and the second pass changes nothing; the missing/phantom/resume cases pass unchanged.
  - [ ] Claim tests on known bytes: a candidate in Librora form imports READY with the candidate URI and the literal contentKey; a candidate whose bracketed fragment is not the content hash (an external numeric id) still imports under the computed MD5, with the document delete never called.
  - [ ] A candidate whose contentKey matches a live READY asset at another URI is AlreadyHeld and left in place; one matching a REMOTE asset is Linked to the candidate URI with no writer call and no new Work.
  - [ ] A candidate already referenced by an asset is excluded before any hashing; a plain-named book reaches the claim list, and an unsupported extension does not.
  - [ ] ViewModel tests with a fake probe: with zero candidates the action is hidden, with two it claims in name order, progress counts 1 of 2 then 2 of 2, and the report lists both outcomes.
  - [ ] Manual on device: copy a Librora-named EPUB into the library folder with a file manager, restart the app and confirm the file survives startup, then Library shows Import from folder (1); claim it and open it. Rename one copy's bracketed fragment to a non-hash number and confirm the claim still imports it under its content hash.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.download.*' --tests 'com.goldrift.librora.domain.library.*' --tests 'com.goldrift.librora.ui.library.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

## Phase 5 — S9: E-ink completion (manual mode, screenshot pass)

The theme, motion scheme, no-ripple indication, per-screen e-ink branches and static progress already exist (S0, completed by the per-screen steps in S6 to S8), and the audit for this phase found no `animate*`, `AnimatedVisibility`, pull-to-refresh or bottom-sheet use in `ui/`. What is missing is visual regression coverage and confirmation that every screen honors §3.10.

Decisions from planning this phase: there is no device detection and no Auto mode. Manufacturer/model allowlists are fragile (new models silently miss) and carry maintenance cost, so the user chooses e-ink On/Off in onboarding (the existing toggle, default Off) and later in Settings (S10). The unused `EinkMode.AUTO` value is removed in S9.1; a stored legacy `auto` reads as Off. Screenshot coverage lands here via Roborazzi on the JVM (Robolectric): goldens for every existing screen in normal and e-ink. Dark-theme goldens wait for the S10 appearance wiring and join in S13. New screens built in S10 and later carry their own e-ink variant, per the S6 to S8 precedent. The grayscale-covers toggle stays plumbing-only until the S10 Settings screen.

### - [x] Step S9.1: Drop Auto mode (`step-s9-1-drop-auto-mode`)

- **Goal:** E-ink mode is manual On/Off only, with the dead Auto value removed before screenshots pin onboarding and Settings.
- **In Scope:**
  - `EinkMode` loses `AUTO`; the storage values `on` and `off` are unchanged. `fromStorageValue` keeps its OFF fallback, so a stored legacy `auto`, an unknown value, or an absent key all read OFF.
  - The snapshot default stays OFF and the `einkEnabled` getter (`mode == ON`) stays the single resolution `LibroraApp` consumes. No detector is added and nothing reads `Build.MANUFACTURER` or `Build.MODEL` for mode purposes.
  - `setEinkEnabled(Boolean)` stays the onboarding and Settings write path (ON/OFF). Onboarding keeps its existing On/Off toggle and copy; no structural onboarding change in this step.
  - `einkAlwaysOn` is not touched here. It stays stored and unread until S10 wires or deletes it (§3.11).
- **Out of Scope:**
  - The grayscale-covers toggle and all other Settings UI (S10), appearance/dark/dynamic-color wiring (S10), any theme or component change.
- **Acceptance Criteria:**
  - [ ] `LibroraSettingsTest` pins the new reading: stored `auto` reads OFF with `einkEnabled` false, absent reads OFF, and `setEinkEnabled(true/false)` round-trips ON/OFF; the AUTO assertions are removed, not weakened into existence checks.
  - [ ] No `EinkMode.AUTO` reference remains in `app/src/main` or `app/src/test`, and no manufacturer/model detection code exists anywhere in `app/src/main`.
  - [ ] `assembleDebug` passes, proving the enum change compiles across the `LibroraApp`, NavHost, Settings and Onboarding call sites.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.settings.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S9.2: Roborazzi screenshot harness and goldens (`step-s9-2-screenshot-harness`)

- **Goal:** Every existing screen has a committed golden in normal and e-ink, verified on the JVM with no device.
- **In Scope:**
  - Roborazzi joins the catalog: a `roborazzi` version and library and plugin entries in `gradle/libs.versions.toml`, the plugin applied in `app/build.gradle.kts`, and the test dependency wired. The chosen version must run against the current Robolectric and Compose setup in `:app:testDebugUnitTest` (native graphics mode); no `androidTest` source set is created.
  - Capture tests live in the `ui/screenshot` test package (`app/src/test/java/com/goldrift/librora/ui/screenshot/`) and render the state-driven screen composables directly: `SearchScreen`, `SearchDetailScreen`, `DownloadsScreen`, `TorBoxFilePicker`, `LibraryWorkDetailScreen`, `SettingsScreen`, `OnboardingScreen`. Callbacks are no-ops; no ViewModel, Hilt graph or nav host is constructed.
  - Each capture renders under `LibroraTheme(eink = false, dynamicColor = false)` and `LibroraTheme(eink = true)`, at one fixed capture size held in a named constant in the test, so goldens are comparable across runs and machines. Locale-dependent rendering stays the Robolectric default used by the existing UI tests.
  - Fixture states are literal UiState and domain constructions in the test, reusing the construction patterns of the existing ViewModel tests: Search in its empty state and with one result, Search detail with one known result, Downloads with one active row, the TorBox picker with two audio candidates, Library with one Work row, Library Work detail with one READY asset, Settings, and Onboarding. Every fixture carries `coverUrl = null`, so covers render as the shape badge and no capture touches the network.
  - Goldens are committed at the location Roborazzi records them, and refreshing them is the `recordRoborazziDebug` task named in Conventions & Verification.
- **Out of Scope:**
  - Dark-theme goldens (appearance wiring is S10; they join in S13), device/emulator screenshot tests, goldens for screens that do not exist yet (their own steps, S10 and later), any visual restyling discovered while capturing (S9.3 owns fixes).
- **Acceptance Criteria:**
  - [ ] A golden exists for each of the nine captures (eight screens, Search in two states) in both themes: 18 images, each showing its fixture's literal title or row content rather than a blank or error frame.
  - [ ] Verification is green on a clean tree and stable across two consecutive runs: the targeted screenshot tests, the full unit suite, and the Roborazzi verify task all pass without recording.
  - [ ] Changing one fixture literal (for example the Library title) makes verification fail and produce a diff image; reverting the literal restores green. The harness compares pixels, it does not silently re-record under the verify command.
  - [ ] No capture performs a network load: every fixture cover is null and the screenshot tests construct no HTTP client.
  - [ ] `assembleDebug` passes with the plugin and dependency applied.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.screenshot.*'`
  - `./gradlew :app:verifyRoborazziDebug`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S9.3: E-ink audit fixes and the device pass (`step-s9-3-eink-audit`)

- **Goal:** The goldens and a manual pass confirm every screen honors §3.10 in e-ink, and any violation found is fixed in this step.
- **In Scope:**
  - Audit each captured screen's e-ink branch, and the shared components it renders through, against the §3.10 invariants: zero-duration motion with explicit None nav transitions, no ripple, no elevation, shadow, blur or alpha fades, static whole-percent progress (never a spinner or a determinate bar), no pull-to-refresh, no bottom sheet (simple dialogs or full-screen pages only), 56dp targets, high-contrast 1dp borders, larger e-ink body text, and grayscale covers when the stored setting is on (its default; the toggle UI is S10).
  - The Downloads notification e-ink path is part of the audit: static percent text and no progress bar in e-ink. It was built in S4/S7, so it changes here only if the audit finds a violation.
  - Fixes are limited to violations of that list on screens that exist today. A shared-component fix lands once in `core/design`, not per screen. A pure-logic fix (for example a percent or presentation mapping) gets a unit test at that seam; a visual-only fix re-records the affected golden in the same commit as the fix.
  - Toggling e-ink in onboarding already re-renders the whole app through `LibroraApp` state with no restart; the audit confirms this end to end and changes it only if it does not hold.
- **Out of Scope:**
  - Device detection or any Auto mode (dropped in S9.1), the grayscale-covers toggle UI and appearance/dark/dynamic-color wiring (S10), the WebView verification screen (§12), e-ink variants for screens that do not exist yet (their own steps, S10 and later), any normal-mode restyling.
- **Acceptance Criteria:**
  - [ ] Each violation found is fixed with its evidence in the same commit: a re-recorded golden for a visual fix, or a failing-then-passing unit test for a logic fix. A screen with no violation keeps its S9.2 golden unchanged; there is no drive-by restyling.
  - [ ] The final tree keeps the grep-proof invariants: no `animate*AsState`, `AnimatedVisibility`, `Crossfade`, pull-to-refresh or bottom-sheet usage appears in `ui/` e-ink branches, and the existing e-ink logic tests (`ui.eink.*`, `core.design` Eink* tests) still pass.
  - [ ] Screenshot verification is green after any re-recorded goldens, with no other golden changing bytes.
  - [ ] Manual on device (a Boox device if available, otherwise a phone with e-ink turned on in onboarding): toggle e-ink in onboarding and confirm the app switches variant immediately with no restart; tour Search, Search detail, Downloads, the TorBox picker (full-screen), Library, Work detail, Settings and Onboarding; start a download and confirm static percent text; open a held book's detail and confirm the cover renders grayscale; confirm no ripple, shadow or animation on anything tapped.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.screenshot.*' --tests 'com.goldrift.librora.ui.eink.*' --tests 'com.goldrift.librora.core.design.*'`
  - `./gradlew :app:verifyRoborazziDebug`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

## Phase 6 — S10: Settings, onboarding completion, backup and the in-app updater

Storage for almost every setting already exists in `LibroraSettings`, `TorBoxApiKeyStore` already saves and clears the only secret, `SearchCache.clear()` exists, and the S7/S8 ViewModel, route-launcher and report patterns are in place. What is missing is every surface that reads those values: `SettingsScreen` shows only the e-ink toggle and the legal row, `LibroraApp` collects only `einkEnabled` and `legalNoticeAccepted`, onboarding has no folder or TorBox step, and there is no backup or updater code at all.

Decisions from planning this phase:

- No source UI in S10. The plan is to switch to extension-based sources and remove the current adapter stack, so building a Sources screen, mirror management, an ABB base URL field or onboarding source toggles now would be thrown away. Existing adapters, `SourceState` storage and the mirror catalogue stay untouched and keep working. Extension-based sources are expanded in Phase 7 (S11) below; hardening, the device matrix and release (S12 to S14) stay outlines until their phases start.
- Backup is a plain ZIP container with no encryption and no passphrase. This supersedes the encrypted container in section 2 and section 3.13 for now: nothing exported is secret, because the TorBox API key is never exported, and the container stays readable with any ZIP tool. Export and import offer three radio modes: metadata only (default), files only, or both. Metadata merges by `contentKey` under the rules in S10.4, which resolve the open item in section 10 for this phase.
- Dead stored settings are deleted, following the S9.1 `EinkMode.AUTO` precedent: `einkAlwaysOn`, `accentColor`, `requestTimeoutSeconds`, `retryCount`, `downloadNotificationsEnabled` and the unused `mirrorOrder` copy in `LibroraSettings` (the live mirror preferences are `MirrorPreferencesRepository` in the same DataStore). Legacy stored values for deleted keys are simply never read. Appearance (light/dark/system) and dynamic color get wired, the grayscale-covers toggle lands (its plumbing is already live), and Advanced keeps only Clear search cache. There is no log-export UI because no log system exists.
- Onboarding stays one scroll page and gains a library folder section and an optional TorBox key section. Neither blocks Accept: only the legal notice gates entry, exactly as today.
- The updater follows section 3.12: a daily foreground check, a badge on the Search Settings gear, a Settings dialog, and "updates are not supported" on debug builds. Real signing arrives in S14, so steps here prove everything else against fakes.

New screens and changed screens re-record their affected Roborazzi goldens in the step that changes them (the S9.3 precedent). Dark-theme goldens still wait for S13.

### - [x] Step S10.1: Settings plumbing, theme wiring and dead-setting deletions (`step-s10-1-settings-plumbing`)

- **Goal:** Every surviving stored setting reaches the app: appearance and dynamic color drive the theme, dead settings are gone, and Settings has a tested ViewModel before its screen is rebuilt.
- **In Scope:**
  - `LibroraSettings` loses `einkAlwaysOn`, `accentColor`, `requestTimeoutSeconds`, `retryCount`, `downloadNotificationsEnabled` and `mirrorOrder`: snapshot fields, flows, setters, keys and the mirror-order encode/decode helpers are removed, and the tests for them are deleted with the assertions, not weakened. `backupIncludeFiles` stays until S10.4 replaces it with the backup mode. No migration reads the deleted keys, so a stored legacy value is inert.
  - Appearance resolution is a pure function in `core/design` (mode plus system-in-dark-theme plus e-ink gives dark or not), and `LibroraApp` collects the settings snapshot and passes resolved `darkTheme` and stored `dynamicColor` into `LibroraTheme`. E-ink still wins inside the theme and `useDynamicColor` still forces dynamic color off in e-ink; the existing system-bar icon behaviour is unchanged.
  - `TorBoxKeyTester` in `data/torbox`: a fakeable seam that tests a candidate key without persisting it, by running one TorBox list call through a `TorBoxClient` built with that candidate. `Ok` and a redacted refusal message are the outcomes; a blank candidate is refused without a call.
  - `ui/settings/SettingsViewModel` (`@HiltViewModel`, created in `LibroraApp` beside the Search, Downloads and Library ViewModels and passed into `LibroraNavHost`, the established pattern): state combines the settings snapshot, `TorBoxApiKeyStore.hasKey` and folder accessibility with the S8.2 revision-bump pattern. Actions write through the existing setters and cover e-ink, grayscale covers, appearance, dynamic color, download concurrency (1 to 3, already clamped), Wi-Fi-only, TorBox test-and-save and clear (through the tester and key store), folder remember, clear completed (through `DownloadController.clearFinished()`) and clear search cache (through `SearchCache.clear()`).
  - `SettingsScreen` is rewired to the ViewModel state with the same two visible sections it has today (Display with the e-ink toggle, About with the legal row), so no control in this step is dead and S10.2 owns the new sections.
- **Out of Scope:**
  - New Settings sections and the folder picker UI (S10.2), onboarding (S10.3), backup (S10.4, S10.5), updater state and UI (S10.6, S10.7), any change to `MirrorPreferencesRepository` or the source adapters.
- **Acceptance Criteria:**
  - [ ] Grep proof: no reference to `einkAlwaysOn`, `accentColor`, `requestTimeoutSeconds`, `retryCount`, `downloadNotificationsEnabled` or `mirrorOrder` remains in `app/src/main` or `app/src/test` outside `MirrorPreferencesRepository`'s own keys, and `LibroraSettingsTest` still pins defaults and round-trips for every surviving field.
  - [ ] Resolver tests pin literals for light, dark and system under both system states, and e-ink resolving to the e-ink scheme path regardless of mode.
  - [ ] ViewModel tests with fakes: e-ink and grayscale toggles write ON/OFF to the settings fake, appearance and dynamic-color writes land, test-and-save with an `Ok` tester persists the key and with a refused tester persists nothing and surfaces the literal message, clear removes the key, clear-completed and clear-cache each call their fake exactly once.
  - [ ] The Settings screen still renders its e-ink toggle and legal row through the ViewModel, the existing screenshot goldens pass unchanged, and `assembleDebug` resolves the new ViewModel binding.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.settings.*' --tests 'com.goldrift.librora.core.design.*' --tests 'com.goldrift.librora.ui.settings.*' --tests 'com.goldrift.librora.data.torbox.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S10.2: Settings screen (`step-s10-2-settings-screen`)

- **Goal:** Settings becomes the one control surface section 3.11 describes, minus the source sections cut for the extension pivot and the backup/updater sections that land in S10.5 and S10.7.
- **In Scope:**
  - `SettingsRoute` (the Downloads/Library route pattern) hosts the OpenDocumentTree folder launcher and passes state down; `SettingsScreen` becomes state-driven (a `SettingsUiState` plus callbacks, no ViewModel inside) so the S9 screenshot fixtures can render it directly.
  - Sections, in order: TorBox (masked key field with show/hide, Test and save disabled while blank or testing, saved state with Clear behind a confirm dialog when a key exists, redacted error text), Downloads (concurrency segmented 1/2/3, Wi-Fi-only switch, storage folder row with Choose/Change and accessible-or-not supporting text, Clear completed calling `clearFinished()` with no confirm, the Downloads-screen precedent), Display (the existing e-ink toggle, grayscale covers switch with copy stating it applies in e-ink mode, Appearance segmented Light/Dark/System disabled while e-ink is on, Dynamic color switch disabled in e-ink), Advanced (Clear search cache with a transient confirmation), and About (version row from the generated `BuildConfig` version values, enabling build-config generation in `app/build.gradle.kts` if it is not already emitted; the existing legal notice row; a sources-and-credits dialog naming LibGen, Z-Library, AudiobookBay and the open-slum.org catalogue as unaffiliated third parties; an open-source licenses dialog listing the direct dependencies from `gradle/libs.versions.toml` with their licenses as static string resources).
  - The TorBox field always starts empty: a saved key is never read back into the UI, and test-and-save follows the S10.1 tester contract in both this screen and onboarding.
  - E-ink presentation follows the Search/Downloads/Library pattern in the same composables: static rows, 56dp targets, simple dialogs only, no animated modifiers. All new copy goes to `res/values/strings.xml`.
- **Out of Scope:**
  - The Backup and Updates sections (S10.5, S10.7; no dead buttons land here), source toggles, health and mirror rows (cut above), onboarding (S10.3), any settings storage change beyond S10.1.
- **Acceptance Criteria:**
  - [ ] ViewModel and presentation tests pin the per-section controls: appearance and dynamic-color controls report disabled in e-ink state and enabled outside it, the folder row offers Choose when unset and Change when accessible, Test and save is disabled for a blank key, and a refused folder pick stores nothing and shows the refusal message while a granted pick clears it.
  - [ ] A tester `Ok` from the field saves the key and swaps the section to its saved state; a refusal keeps the field text, shows the redacted message and leaves `hasKey` false; Clear behind its confirm removes the key.
  - [ ] Clear completed and Clear search cache each invoke their S10.1 fake once from the rendered actions.
  - [ ] Settings screenshot goldens are re-recorded for the new screen in normal and e-ink, each showing literal section content (TorBox, Downloads, Display, Advanced, About) rather than a blank frame, and verification is green without recording.
  - [ ] Manual on device: switch appearance light/dark/system and dynamic color and confirm the theme follows live; toggle grayscale covers and confirm a held book's detail cover changes only in e-ink; test a bad TorBox key (refused, nothing saved) and a good key (saved, then cleared).
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.settings.*' --tests 'com.goldrift.librora.ui.screenshot.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:verifyRoborazziDebug`
  - `./gradlew :app:assembleDebug`

### - [x] Step S10.3: Onboarding completion (`step-s10-3-onboarding-completion`)

- **Goal:** First run offers the library folder and the optional TorBox key on the existing single page, without blocking entry on either.
- **In Scope:**
  - `ui/onboarding/OnboardingViewModel` (`@HiltViewModel`, created in `LibroraApp` beside the other ViewModels): e-ink toggle writes, folder state from `StorageFolder` (tree URI present, accessible, remember result, revision bump after a pick), and the TorBox candidate field with test-and-save and clear through the S10.1 tester and `TorBoxApiKeyStore`. Picks and saves persist immediately, so killing the app mid-onboarding keeps them for the next launch.
  - The onboarding route wrapper hosts the OpenDocumentTree launcher (the Downloads pattern); `OnboardingScreen` stays state-driven for screenshots. Section order on the single scroll page: Display (existing e-ink toggle), Legal notice (existing), Library folder (Choose library folder action while unset or inaccessible, stored confirmation once accessible, copy stating the folder can be chosen or changed later in Settings and Downloads, refusal message on a refused pick), TorBox API key (optional; masked field plus Test and save while no key is saved, saved state plus Clear when one is, copy stating it can be added later in Settings). The expressive and e-ink variants both gain the two sections; no source toggles appear.
  - Accept and continue is unchanged: it records legal acceptance only and works with no folder picked and no key saved. The Downloads folder banner and the Search magnet fallback remain the safety nets, exactly as today.
- **Out of Scope:**
  - Multi-step wizard navigation, source toggles (cut above), Settings (S10.2 owns the same TorBox and folder controls there), any change to when onboarding shows (still until legal acceptance).
- **Acceptance Criteria:**
  - [ ] ViewModel tests: Accept with neither folder nor key still records legal acceptance; a granted folder pick stores the URI and reports accessible, a refused pick stores nothing and reports the refusal; TorBox test-and-save matches the Settings contract (Ok saves, refusal persists nothing); the e-ink toggle writes through.
  - [ ] Onboarding screenshot goldens are re-recorded in normal and e-ink with the folder and TorBox sections visible in their literal no-folder/no-key copy, and verification is green without recording.
  - [ ] Manual on device on a fresh install: tap Accept with nothing picked and confirm the Downloads banner still offers the folder picker; relaunch into onboarding, pick the folder and confirm the banner is gone; paste a bad TorBox key and confirm the refusal with nothing saved, then a good key (or skip) and Accept into Search.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.onboarding.*' --tests 'com.goldrift.librora.ui.screenshot.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:verifyRoborazziDebug`
  - `./gradlew :app:assembleDebug`

### - [x] Step S10.4: Backup container, export and import (`step-s10-4-backup-domain`) — superseded, code removed

- **Goal:** A user can export the library metadata, the held files, or both into one plain ZIP, and import any of the three back by merging on `contentKey`, with no data written for a malformed file.
- **In Scope:**
  - `BackupMode` (METADATA_ONLY, FILES_ONLY, BOTH) is persisted in `LibroraSettings` as a stored string defaulting to METADATA_ONLY, replacing `backupIncludeFiles`, which is deleted with its tests; a legacy stored boolean is never read. The mode is the export dialog's radio choice in S10.5, not an import setting: import always does what the container actually holds.
  - Container: a streaming ZIP written entry by entry. `metadata.json` (present in METADATA_ONLY and BOTH) carries `formatVersion` 1, `exportedAt`, `mode`, and arrays for works, assets, asset sources, tags, work tags and source states, a settings object holding every surviving snapshot field except `downloadFolderUri` and the backup mode itself, and a files array mapping each included asset's `contentKey` to its opaque entry name (`files/0001.<ext>`, numbered in export order) and the file name the document carries. File entries hold the bytes of READY assets that have a stored document. Excluded always: download jobs, the TorBox torrent cache, search history (an unused table), cover documents, `.part` files, the folder URI, and the TorBox key (the exporter takes no key store, so exclusion is structural). Every exported string field (titles, source URLs, last errors) passes through `Redactor` at write time. `AssetSourceDao` gains `getAll()` so export can read asset sources without a Flow.
  - Export (`domain/library`): streams the ZIP to a caller-supplied `OutputStream`. A READY asset whose document cannot be opened is skipped and named in the export report; the export still succeeds for metadata modes, and FILES_ONLY with zero files written is refused. The report carries the mode, row counts and skipped file names.
  - Import: the incoming stream is copied to an app-private temp file first (the importer temp-file pattern), then the manifest is validated (supported `formatVersion`, decodable shape) before anything is written; a malformed or unsupported container is refused with zero Room writes and zero folder writes, and the temp file is deleted on every outcome. With files present (FILES_ONLY or BOTH), an inaccessible library folder refuses the whole import before any write; metadata-only import never needs the folder.
  - Files-only import reuses the S8.4 importer core: it gains an `InputStream`-plus-name entry point (the picker path keeps its behaviour and tests) and each file entry is claimed through it, so hashing, dedupe and Linked/AlreadyHeld outcomes are the importer's, reported per file name.
  - Both-mode import places files before merging metadata: an entry whose `contentKey` already exists in Room is skipped without a folder write (already held), otherwise the entry streams to a temp file and into the folder through `SafeDocumentWriter` under the manifest `fileName`, recording the placed URI per `contentKey`. A missing entry or failed placement restores that asset as REMOTE with no URI and is reported per file.
  - Metadata merge runs in one Room transaction under these rules: (1) a Work whose id is absent is inserted verbatim, a Work whose id exists keeps the existing row; (2) an asset matched by `contentKey` keeps the existing asset row entirely, a new asset is inserted with its backup id unless that id collides with a different `contentKey`, in which case it gets a new UUID (the `contentKey` never changes), with the placed URI in BOTH mode, the verbatim backup URI and state in METADATA_ONLY mode, and REMOTE with no URI for an unplaced BOTH asset; (3) a backup Work that gains no new asset because all of its assets matched existing assets under a different Work is not inserted, and its tag assignments union onto that existing Work instead; (4) asset sources union by `(sourceId, sourceRef)` per asset, missing rows inserted with `isPrimary` false against existing assets and verbatim against new ones, so the existing primary is never displaced; colliding row ids are regenerated; (5) tags insert by id, a tag whose name already exists under a different id (case-insensitive) maps to the existing tag, and work-tag assignments union with insert-ignore; (6) source states upsert by source id; (7) incoming `sourceUrl` and `lastError` values pass through `Redactor` again on import. Settings from the manifest apply only after the transaction commits. A transaction failure deletes any just-placed documents (best effort) and refuses the import.
  - Import and export reports are literal outcome lines in the Library import report style (per file or title, placed/held/missing/refused), consumed by S10.5.
- **Out of Scope:**
  - Any encryption or passphrase (cut above), the Settings backup UI (S10.5), restoring download jobs or the folder grant, cover documents, automatic export, cloud or share destinations beyond the UI's file pickers.
- **Acceptance Criteria:**
  - [ ] Export tests on known rows: the ZIP's `metadata.json` parses to literal fixture works, assets, sources, tags and settings (folder URI absent), a READY asset's entry bytes equal the fixture document bytes, and the archive text contains neither the fixture TorBox key, a fixture presigned URL, nor a fixture download-job error message.
  - [ ] Round-trip: export METADATA_ONLY from one in-memory database and import into an empty one; every table matches the fixture rows literally (ids and the one primary preserved), the imported settings carry the fixture appearance and concurrency with no folder URI, and the jobs table stays empty.
  - [ ] Merge tests pin the rules with literals: an existing `contentKey` keeps its asset and gains only the missing source and tag, a cross-device backup Work with all assets matched is not duplicated and its tags land on the existing Work, a tag name collision maps to the existing tag id, and exactly one primary survives per asset.
  - [ ] Both-mode tests with a fake writer: a new asset's URI becomes the placed document URI, an already-held `contentKey` causes no writer call, a missing entry restores REMOTE with a null URI, and a Room failure after placement deletes the placed document.
  - [ ] Files-only import through a fake importer core reports Imported then AlreadyHeld for a repeated container, and a files-carrying import with an inaccessible folder is refused with zero writes while a metadata-only import under the same conditions succeeds.
  - [ ] A non-ZIP stream, an unsupported `formatVersion`, and garbage `metadata.json` are each refused with zero Room rows, zero writer calls and no temp files left behind.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.domain.library.*' --tests 'com.goldrift.librora.data.settings.*' --tests 'com.goldrift.librora.data.download.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S10.5: Backup Settings UI (`step-s10-5-backup-ui`) — superseded, code removed

- **Goal:** The S10.4 container is reachable from Settings: choose a mode, export to a picked file, import a picked file, and read the literal report.
- **In Scope:**
  - The Settings Backup section (added by this step, after Downloads): the three-mode radio bound to the persisted `BackupMode`, an Export button and an Import button. The Settings route hosts a CreateDocument launcher for export (ZIP mime type, suggested name built from the mode and an injected clock date) and an OpenDocument launcher for import; the ViewModel streams through the S10.4 exporter/importer seams (export to the resolver output stream, import from the resolver input stream) and exposes exporting/importing state plus the report.
  - Import shows a confirm dialog first stating that import merges by book identity and keeps existing books, then runs; the finished report lists the S10.4 outcome lines until dismissed (the Library import report pattern). A files-carrying container picked while the folder is inaccessible surfaces the S10.4 refusal with copy pointing at the Downloads folder row in the same section; the domain refusal is authoritative either way.
  - Export failures (unwritable destination, zero files in FILES_ONLY) and import refusals show redacted messages; nothing is written to Room for a refused import.
  - E-ink: the same section and dialogs statically, simple dialogs only, 56dp targets.
- **Out of Scope:**
  - Passphrase UI (no encryption), automatic or scheduled export, backup to a folder instead of a single picked file, any change to the S10.4 format or merge rules.
- **Acceptance Criteria:**
  - [ ] ViewModel tests with fake exporter/importer: selecting a radio mode persists it and the export call receives it, a successful export writes to the fake stream and reports counts, an import surfaces the fake report's literal lines in order and dismiss clears them, and a refused import leaves the state with the refusal line and no other change.
  - [ ] Route tests or state tests prove the folder gate copy appears for a files-mode import with no accessible folder and not for metadata-only.
  - [ ] Settings screenshot goldens are re-recorded with the Backup section in normal and e-ink, showing the literal radio labels, and verification is green without recording.
  - [ ] Manual on device: export Metadata only and open the ZIP to confirm `metadata.json` is readable; export Both with one downloaded book, clear the app data, pick the folder, import the same file and confirm the book is READY and opens; import it again and confirm the report says already held with no duplicate.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.settings.*' --tests 'com.goldrift.librora.domain.library.*' --tests 'com.goldrift.librora.ui.screenshot.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:verifyRoborazziDebug`
  - `./gradlew :app:assembleDebug`

### - [x] Step S10.6: Updater core: manifest, checker and persistence (`step-s10-6-updater-core`)

- **Goal:** The fixed `latest.json` is fetched, validated exactly as section 3.12 requires, and a newer release is persisted as pending under the daily-check rules, with no UI yet.
- **In Scope:**
  - `core/updater` gains the manifest model and pure validator: an `https` URL on `github.com` under `/GoldRift/Librora/releases/download/`, a positive size, a SHA-256 of exactly 64 hex characters (stored lowercase), and a `MAJOR.MINOR.PATCH` version with minor and patch below 100 whose computed `versionCode` (`major * 10000 + minor * 100 + patch`, section 3.12) equals the manifest `versionCode`. Anything else is malformed and dropped, never repaired.
  - A dedicated updater transport seam (one fetch of a URL to bytes plus content length) with a production OkHttp client that follows redirects only to `github.com` and `objects.githubusercontent.com` (the host allowlist is a pure, tested predicate applied to every redirect target), sends no cookies, and uses the shared timeouts. The scraper clients and their allowlist are untouched.
  - `InstalledVersionProvider` seam supplying the installed version name, version code and whether this build may self-update (release build of `com.goldrift.librora` only, section 3.12; the production implementation reads the package manager and the build type, enabling build-config generation if needed).
  - `UpdateChecker` (injectable clock, transport, settings): `check(manual)` returns Unsupported without any network call on an unsupported build; an automatic check inside 24 hours of the last attempt returns the persisted pending state without fetching, while a manual check always fetches. A fetched manifest at or below the installed `versionCode` clears any pending update; a newer one persists the pending manifest. Every attempt records the check time, a failed automatic check keeps the previous pending update, and a failed manual check surfaces a redacted failure. Pending manifest JSON, last-check time and the badge-seen `versionCode` persist as new `LibroraSettings` fields (the existing `automaticUpdateCheck` setting gates automatic checks at the call sites in S10.7).
  - A badged-state read for the UI: update available means a pending manifest exists whose `versionCode` differs from the seen one.
- **Out of Scope:**
  - Downloading or installing the APK (S10.7), the Settings Updates section, the gear badge, the automatic-check call site, release signing and the real `latest.json` (S14).
- **Acceptance Criteria:**
  - [ ] Parser tests pin one valid literal manifest field by field and reject each malformation with no partial value: non-https, foreign host, wrong path prefix, zero and negative size, short and non-hex SHA-256, minor or patch at 100, and a `versionCode` that does not equal the formula.
  - [ ] Checker tests with a fake transport and clock: a newer manifest persists pending and badges, an equal or older manifest clears pending, a second automatic check inside 24 hours makes no fetch and the check at exactly 24 hours fetches, a manual check inside the window fetches, an automatic failure keeps the old pending while a manual failure surfaces the literal redacted message, and an unsupported build returns Unsupported with zero fetches.
  - [ ] Redirect-allowlist tests pin the predicate: `github.com` and `objects.githubusercontent.com` pass, a look-alike host and a non-https URL fail.
  - [ ] Settings tests pin round-trips for the pending manifest, last-check time and seen version code, and `assembleDebug` resolves the new bindings.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.core.updater.*' --tests 'com.goldrift.librora.data.settings.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S10.7: Updater installer and UI (`step-s10-7-updater-installer`)

- **Goal:** A pending update downloads into a `PackageInstaller` session with size and SHA-256 checked while streaming, the system installer confirms it, and the user sees the badge, the dialog and honest progress in both modes.
- **In Scope:**
  - Manifest: `REQUEST_INSTALL_PACKAGES` permission and `UpdaterInstallReceiver` (not exported), which maps installer statuses to outcomes: pending user action launches the system confirmation intent, success clears the pending manifest and marks the version seen, every other status surfaces as a failure with a redacted message.
  - `ApkInstaller` over a fakeable session port (create session, open write, fsync, commit with a `PendingIntent`, abandon): streams the APK from the S10.6 transport straight into the session (no second disk copy), counts bytes and hashes in the same pass, and abandons without committing on a content-length or size mismatch, a SHA-256 mismatch, or any IO failure. The commit intent is mutable on API 31+ (section 3.12). Progress reports streamed bytes against the manifest size. When `canRequestPackageInstalls()` is false the outcome is needs-permission and no session is created.
  - `LibroraApplication` launches one automatic check at process start when `automaticUpdateCheck` is on (the existing reconciler/catalogue launch pattern); the checker singleton also exposes the badge flow the Search gear reads.
  - Settings gains the Updates section: automatic-check switch, status line (installed version, or unsupported-build text with no controls on debug builds), Check now (manual, bypasses the interval, failures shown), and an Update available row when pending exists. The update dialog shows version, formatted size and scrollable notes, then Download and install with progress (determinate by whole percent normally; static percent text in e-ink), Cancel abandoning the session, and, when install permission is missing, a primary action opening `ACTION_MANAGE_UNKNOWN_APP_SOURCES` through a route-level launcher seam. Opening the dialog marks the pending version seen, which clears the badge.
  - The Search Settings gear shows a badge while the badge flow is true (a dot in normal mode, a static bordered dot in e-ink, no animation either way), driven by a new `SearchUiState` field the Search ViewModel fills from the checker.
- **Out of Scope:**
  - Silent install (the system confirmation is always shown), resuming an interrupted APK download, multiple APKs or ABI splits, Obtainium changes, and the signed release that makes a real install possible (S14).
- **Acceptance Criteria:**
  - [ ] Installer tests with a fake session port and fake transport: a size mismatch and a SHA-256 mismatch each abandon and never commit, a matching stream commits exactly once with the expected package name and a mutable fill-in intent on the recorded call, the needs-permission outcome creates no session, and progress callbacks report the literal streamed byte counts.
  - [ ] Receiver mapping tests pin each status (pending user action, success clearing pending and marking seen through the settings fake, failure and unknown statuses surfacing their messages).
  - [ ] ViewModel tests: opening the dialog marks the version seen and clears the badge flow, Check now surfaces a manual failure line, unsupported builds expose no check or install actions, and the install-permission state renders the settings action instead of Download.
  - [ ] Search presentation tests pin the gear badge present and absent from the badge state in both modes, and Settings/Search screenshot goldens are re-recorded for the badge and Updates states with verification green without recording.
  - [ ] Manual on device (limited until S14 signs a release): the debug build shows "updates are not supported" and makes no network call on Check now; with automatic check on and the network in airplane mode, startup leaves no pending update and no crash; with a pending manifest injected by a test build, the dialog streams progress to the system confirmation and abandoning it leaves the installed version untouched.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.core.updater.*' --tests 'com.goldrift.librora.ui.settings.*' --tests 'com.goldrift.librora.ui.search.*' --tests 'com.goldrift.librora.ui.screenshot.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:verifyRoborazziDebug`
  - `./gradlew :app:assembleDebug`

## Phase 7 — S11: Extension-based sources

The Kotlin adapter stack (`LibGenSourceAdapter`, `ZLibrarySourceAdapter`, `AbbSourceAdapter`), the SLUM mirror catalogue and `MirrorPreferencesRepository` are replaced by user-installable source packages. Extensions run as JavaScript in an embedded interpreter behind host-provided bridges, so no extension code runs with the app's privileges and none can reach the TorBox key. HTTP classification, host allowlists and TorBox stay in the app.

Decisions from planning this phase:

- One execution model only: JavaScript in an embedded QuickJS interpreter. A package is a ZIP (`*.librora-source.zip`) holding `manifest.json` and `main.js`. No DEX, no extension APKs, no declarative second authoring model.
- Bridges are the whole API: `fetch` (host-enforced HTTPS, manifest host allowlist on the first hop and every redirect, shared `ResponseClassifier`, per-host rate limiting), `parseHtml` with CSS query helpers over host-held JSoup handles, `cryptoSha1Hex`, `powSha1Solve(seed, byteIndex, expectedHex, maxTries)`, `applyCookies(host, values)` for the declared PoW capability, a frozen per-source `settings` object, and redacted `log`. There is no bridge to TorBox, files, other sources' settings or Android APIs, so an extension cannot reach the stored API key.
- DiamWall stays generic: the extension extracts the seed, byte index and compared bytes from the challenge page; the host bridge runs the SHA-1 counter search (the current `DiamWallSolver` algorithm, moved behind the bridge) and the host cookie jar carries `c_token`/`c_time`. No Z-Library-specific code remains in the app.
- Trust is signed repos only. A repo is a user-added HTTPS index URL serving a signed envelope; the first use of a repo signing key needs fingerprint confirmation, after which the key is pinned. Unsigned packages are refused. Adding a repo consents to silent auto-updates (checked at launch and at most every 6 hours, manual refresh bypasses), applied only for monotonic versions with a supported `apiVersion`, verified signature/size/SHA-256, and a load probe; a failed probe keeps the last-known-good version. A signed index may remotely disable a source until the index re-enables it.
- `apiVersion` is a supported range, not an exact match: the host ships support for the current and previous bridge versions (today just version 1) and a source outside the range shows a needs-newer-or-older-Librora state instead of loading.
- The project runs an official repo in a separate `GoldRift/Librora-extensions` repository, published by that repo's CI under a dedicated ECDSA P-256 key whose fingerprint is pinned in the app. The three ported packages also ship embedded in the APK and install on first run, so a fresh install has working sources before any repo is added.
- Source identity becomes a validated string. The ported sources keep the legacy ids `LIBGEN`, `ZLIBRARY` and `ABB` byte-for-byte, so existing `SourceState`/`AssetSource` rows, provisional contentKeys and backup v1 files stay valid; new extensions use lowercase reverse-DNS ids. Ids may not contain a colon or whitespace (the contentKey separator), and legacy ids are reserved to the official signer.
- SLUM is deleted. Each extension declares its ordered host list in its manifest and repo updates refresh it. Anna's Archive, WeLib and the WebView challenge path stay deferred (§12); a challenge tier the extension cannot solve still reports `Blocked`.
- Per-source user settings are declared in the manifest schema (typed fields with defaults) and rendered generically in Settings > Sources. AudiobookBay's base URL becomes its declared `url` setting, still validated host-side against `audiobookbay.lu` and `www.audiobookbay.lu`. `LibroraSettings.abbBaseUrl` is migrated into extension settings and deleted.
- Extensions return only a direct URL, a magnet/info hash, or typed failures in the existing `SourceResult` taxonomy. The host validates resolved direct URLs against the manifest hosts before the download engine sees them, owns TorBox (key, `createtorrent`, `requestdl`, presigned URLs), and redacts before persistence exactly as today.

New screens re-record their Roborazzi goldens in the step that changes them (the S9.3 precedent).

### - [x] Step S11.1: Source identity becomes a string (`step-s11-1-source-id-string`)

- **Goal:** Source ids are validated strings instead of the `SourceId` enum, with every stored value unchanged.
- **In Scope:**
  - `SourceId` becomes a `@JvmInline value class` wrapping a `String`, with the constants `LIBGEN`, `ZLIBRARY`, `ABB`, `ANNAS` and `WELIB` keeping their exact storage values. `storageValue`/`fromStorageValue` call sites become the wrapped value; no `entries` iteration remains.
  - Construction validates the id: non-blank, at most 64 characters, no colon or whitespace, matching `^[A-Za-z0-9][A-Za-z0-9._-]*$`. The ported three keep their uppercase legacy ids; new extension ids are validated lowercase reverse-DNS in S11.2, not here. An unknown-but-valid id parses instead of throwing, so `ContentKey.parse` accepts provisional keys for installed extensions.
  - Room converters pass the string through. Stored values are byte-identical, so if the exported schema JSON is unchanged the database version stays 2 with no migration; if the identity hash changes, bump to version 3 with an identity `Migration` and pin it in `LibroraDatabaseTest`.
  - `SourceStateRepository.withDefaults` stops iterating the enum: defaults are synthesized only for the known seed ids (`LIBGEN`, `ZLIBRARY`, `ABB`) in that order, which is also the registry order the S6 primary tie-break observes today. `SourceRegistry.all()` keeps that order until S11.4 makes it dynamic.
  - Backup v1 keeps working: exporter/importer write and read the same literal id strings, and `SourceIdHostResolver` maps the three seed ids to their current host buckets.
- **Out of Scope:**
  - Extension registries, stored extensions and manifest validation (S11.2, S11.4), any change to contentKey formats or backup `formatVersion`.
- **Acceptance Criteria:**
  - [ ] No `SourceId` enum, `entries` use or `fromStorageValue` remains in `app/src/main`, and the mechanical call-site changes keep the full unit suite green.
  - [ ] A provisional key built for `ZLIBRARY` still renders the literal `EBOOK:SOURCE:ZLIBRARY:<fixture ref>`, parses back, and a valid unknown id (a fixture extension id) round-trips through `ContentKey.parse`.
  - [ ] Ids with a colon, whitespace, or over 64 characters are refused at construction; the three legacy constants equal their old storage values.
  - [ ] A database written with version-2 rows (enabled `LIBGEN` source state, an `AssetSource` with `sourceId = "ZLIBRARY"`) opens after the change and reads the same values; backup round-trip tests pass with literal ids unchanged.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.core.model.*' --tests 'com.goldrift.librora.core.database.*' --tests 'com.goldrift.librora.data.sources.*' --tests 'com.goldrift.librora.domain.library.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S11.2: Extension package and manifest contract (`step-s11-2-extension-package`)

- **Goal:** The package format is defined and validated as pure JVM code before any JavaScript runs.
- **In Scope:**
  - Package `data/extensions`: a ZIP named `*.librora-source.zip` holding `manifest.json` (required, at most 64 KiB) and `main.js` (required, at most 1 MiB); at most 16 entries and 2 MiB total uncompressed. Entry names with `../`, absolute paths, duplicates or backslashes are refused. Unzip goes to a caller-supplied directory behind a stream seam so tests never touch the network or real app files.
  - Manifest model parsed with the existing Gson dependency: `id`, `name`, `version` (semver `MAJOR.MINOR.PATCH`, compared numerically), `apiVersion` (positive int), `mediaTypes` (non-empty subset of `ebook`/`audiobook`), `hosts` (non-empty ordered hostnames), `capabilities` (subset of `search`, `detail`, `resolveDownload`, `resolveTorrent`, `challenge.powSha1`), `pagination` (`page`/`offset`/`none`), `filters` (typed declarations keyed to the existing `FilterDimension` names) and `settings` (typed fields: `text`, `url`, `select` with options, `bool`, `number`; each with a default and a label).
  - Validation rules: `id` is a legacy constant or lowercase reverse-DNS (`^[a-z][a-z0-9]*(\.[a-z][a-z0-9]*)+$`, no colon/whitespace, at most 64 characters); `name` is non-blank and capped; every host is a bare lowercase hostname (no scheme, userinfo, port or path), not an IP literal in a private/loopback/link-local range and not `localhost`; `challenge.powSha1` requires the `search` capability; unknown fields are ignored, unknown enum values refused. Every refusal is a typed value with a literal message, never a partial manifest.
  - A `url`-typed settings field may declare `allowedHosts`; values are validated host-side (HTTPS, port 443, no userinfo) against that list wherever they are set, in S11.4 and S11.7. The settings schema itself is validated here.
  - The supported `apiVersion` set lives in one constant (today `{1}`); the validator reports a manifest apiVersion outside it as a distinct `UnsupportedApi` outcome rather than a malformed manifest.
- **Out of Scope:**
  - Running `main.js`, bridges and the adapter (S11.3), installing/storing packages (S11.4), repo fetching and signatures (S11.5).
- **Acceptance Criteria:**
  - [ ] One literal valid manifest parses field by field, including its filters/settings schema and the declared capabilities.
  - [ ] Each malformation is refused with no partial value: a colon in the id, an uppercase non-legacy id, an empty host list, a host with a scheme or port, a `192.168.x.x` or `127.0.0.1` host, an unknown capability or media type, a non-semver version, `apiVersion` 0, and a `powSha1` capability without `search`.
  - [ ] ZIP tests pin the refusals: missing `main.js`, a `../evil.js` entry, a duplicate entry, and an oversize script each leave the target directory untouched.
  - [ ] A manifest with `apiVersion` 99 yields `UnsupportedApi`, and a supported range containing 1 accepts the literal fixture manifest unchanged.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.extensions.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S11.3: QuickJS runtime, host bridges and the extension adapter (`step-s11-3-quickjs-runtime`)

- **Goal:** A JavaScript source runs behind the existing `SourceAdapter` contract, with every network, parsing and crypto capability mediated by the host.
- **In Scope:**
  - Spike gate first: a pinned QuickJS Android artifact is added to `gradle/libs.versions.toml` (minSdk 26, arm64-v8a/arm-v7a/x86_64 coverage, license recorded). If no maintained artifact loads and evaluates under this repo's Robolectric unit tests, the step stops and reports alternatives instead of vendoring an unreviewed binary. No other artifact is substituted silently.
  - `JsRuntime` seam: one top-level call creates a fresh QuickJS context, installs the bridges for one extension, evaluates `main.js`, invokes the named entry (`search`, `detail`, `resolveDownload`, `resolveTorrent`), and destroys the context. A 30 second per-call timeout and a global concurrency cap apply; a JS exception, timeout or non-object return becomes a redacted `SourceResult.Error` and never reaches other sources.
  - Bridges, all host-implemented: `fetch(url, {method, headers, body})` and `fetchText` over a `SourceHttpClient` built with `InitialRequestPolicy`/`RedirectPolicy` from the manifest hosts (HTTPS, port 443, no userinfo, every redirect hop revalidated, private/loopback/link-local refused), returning `{status, headers, body}` on success, a typed challenge result carrying the `ChallengeSignal` and body once, and typed rate-limited/refused outcomes mirroring `HttpResult`; `parseHtml(html)` returning an opaque handle plus `queryAll`/`text`/`attr`/`html` over host-held JSoup elements, handles dying with the call; `cryptoSha1Hex(value)`; `powSha1Solve(seed, byteIndex, expectedHex, maxTries)` returning `{counter, seconds}` or null, reusing the current solver algorithm; `applyCookies(host, values)` storing into the host's per-source, per-host in-memory jar, refused unless the manifest declares `challenge.powSha1`; frozen `settings`; redacted `log`.
  - The JS entry contract: `search(request)` receives `{query, page, filters}` with only the declared filter dimensions present, and returns a plain array of item objects (`sourceRef`, `sourceUrl`, `title`, and the optional metadata/hash fields `SourceItem` carries) or a typed outcome object (`empty`, `blocked`, `rateLimited`, `refused`, `error`). Host code builds real `SourceItem`s, so hash invariants and contentKey derivation stay host-side; whatever JS returns is untrusted input.
  - `ExtensionSourceAdapter` implements `SourceAdapter` from the manifest: capabilities and `searchFilterDimensions` from the declarations, `detail`/`resolveDownload`/`resolveTorrent` passed the stored item/target fields, and every resolved direct URL revalidated (HTTPS, port 443, no userinfo, host in the manifest list) before it leaves the adapter. Undeclared capabilities refuse without invoking JS.
- **Out of Scope:**
  - Persisting installed packages or a dynamic registry (S11.4), repo downloads and signatures (S11.5), the three real sources (S11.6), `SourceSettings` UI (S11.7).
- **Acceptance Criteria:**
  - [ ] The spike test loads the real QuickJS runtime in `testDebugUnitTest`, evaluates a trivial script, and calls `powSha1Solve` for the known DiamWall fixture seed returning the literal answer the current solver test pins (expected value is an independent literal, not recomputed).
  - [ ] A tiny JS fixture source in the test converts fetched fixture HTML into one item with literal title, MD5 hash and the host-derived `EBOOK:MD5:<literal>` contentKey; a mangled return (blank title, MD5 item without a hash, unknown format) and a throwing script each become typed failures, not crashes.
  - [ ] Bridge tests with a fake transport pin the boundary: a fetch to a host outside the manifest, a redirect to a foreign or private host, and `applyCookies` without the PoW capability are all refused before any call; a challenge response surfaces exactly once with its signal.
  - [ ] `resolveDownload` returning an `http://` URL, a non-443 port, userinfo, or a host outside the manifest is refused by the adapter; a calling code path that skips the adapter is not introduced.
  - [ ] An undeclared capability (`detail` on a search-only manifest) refuses without evaluating JS, proved by a counting fake runtime.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.extensions.*' --tests 'com.goldrift.librora.core.network.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S11.4: Extension store, registry and per-source settings (`step-s11-4-extension-store`)

- **Goal:** Installed packages persist across restarts, the registry serves them dynamically, and per-source settings have a validated home.
- **In Scope:**
  - `ExtensionStore` seam over app-private files (`filesDir/extensions/<sourceId>/<version>/` holding `manifest.json` + `main.js`, plus a current-version pointer and the previous version kept for rollback): `install(packageDir, origin)`, `installed(sourceId)`, `list()`, `remove(sourceId)`, `rollback(sourceId)`. Staging swaps atomically: a failed install leaves the current version untouched. Removing a source deletes only its package files; `SourceState` and `AssetSource` rows stay.
  - A new `InstalledExtension` Room entity (sourceId primary key, name, version, apiVersion, origins: repo URL or `seed`, signer fingerprint, manifest JSON, installed-at, remotely-disabled flag) with a migration from the then-current version and exported schema; S11.1's no-bump outcome is revisited here if the schema changes anyway.
  - `SourceRegistry` is rebuilt over the store: `all()` returns seed-legacy order (`LIBGEN`, `ZLIBRARY`, `ABB`) first, then remaining ids sorted; `enabled()` filters by `SourceState.enabled` with defaults synthesized from the installed list (not the old enum), and remotely-disabled sources are excluded from both. The Hilt `Set<SourceAdapter>` multibinding is replaced by a registry the store feeds, behind the same `all()`/`find()`/`enabled()` API search and downloads already use.
  - `SourceIdHostResolver` stops mapping the enum: the per-host bucket is the extension's first declared host from its manifest, supplied by the registry (the `SearchHostResolver` interface search already consumes is unchanged).
  - `ExtensionSettingsRepository` (DataStore, keyed by source id) stores values validated against the manifest schema from S11.2, including `allowedHosts` on `url` fields; unknown keys are dropped on read, invalid writes refuse and write nothing. `LibroraSettings.abbBaseUrl` migrates one-way: on first ABB install a present legacy value is validated and copied, then the snapshot field, flow, setter and key are deleted. Backup import keeps reading a legacy `abbBaseUrl` from v1 containers and routes it to the ABB extension settings; export stops emitting the field and `formatVersion` stays 1.
- **Out of Scope:**
  - Repo fetching, signature verification and auto-update (S11.5), the Sources UI (S11.7), deleting the Kotlin adapters (S11.7).
- **Acceptance Criteria:**
  - [ ] Install-then-restart (a fresh registry over the same store/tempdir) still lists the source with its manifest capabilities; remove hides it from `all()`/`enabled()` while its `AssetSource` fixture row survives.
  - [ ] A staged install of a probe-failing package leaves the previous version current; `rollback` restores the literal previous version string.
  - [ ] Settings tests pin: a valid ABB base URL round-trips under the ABB id only, an `http://` or foreign-host value is refused with nothing written, and the legacy `abbBaseUrl` snapshot value lands in extension settings and clears the old key.
  - [ ] A backup v1 fixture carrying `abbBaseUrl` imports it into ABB extension settings; a newly exported container contains no `abbBaseUrl` field.
  - [ ] Registry order test: with LIBGEN, ZLIBRARY, ABB and one reverse-DNS fixture source installed, `all()` is the literal legacy-three-then-fixture order, and the S6 primary-source tie-break observations still pass.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.extensions.*' --tests 'com.goldrift.librora.core.database.*' --tests 'com.goldrift.librora.data.settings.*' --tests 'com.goldrift.librora.domain.library.*' --tests 'com.goldrift.librora.domain.search.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S11.5: Signed repositories and the extension updater (`step-s11-5-signed-repos`)

- **Goal:** Repos are added by URL, their signed index is verified, and packages update silently with probe-and-rollback and a signed kill switch.
- **In Scope:**
  - Index format: an HTTPS JSON envelope `{"payload": "<base64>", "keyId": "...", "signature": "<base64 ECDSA-P256-SHA256>"}` where the decoded payload is `{"generatedAt": ..., "sources": [{"id", "version", "file": {"url", "size", "sha256"}}], "disabled": ["<sourceId>", ...]}`. The signature covers the decoded payload bytes exactly. A dedicated transport (the updater-client pattern, not the scraper allowlist) validates the index URL and every redirect: HTTPS, no userinfo, standard port, no private/loopback/link-local hosts, at most 5 hops.
  - `RepoTrustStore` (DataStore): user repo URLs, per-repo last-check time, and pinned keys (keyId, DER public key, fingerprint = SHA-256 hex of the DER). A check whose keyId is unpinned returns a `NeedsConfirmation(fingerprint, keyId)` outcome and installs nothing; confirming pins it. The official repo fingerprint is a pinned constant in code, filled from the real key in S11.7 (empty until then, meaning the official repo is treated like any other on first use). Legacy/reserved ids (`LIBGEN`, `ZLIBRARY`, `ABB`) are accepted only from a repo whose pinned fingerprint equals the official constant once it is set.
  - `ExtensionUpdater`: automatic checks run at process start (`LibroraApplication`, the S10.7 pattern) and at most every 6 hours per repo by an injectable clock; manual refresh bypasses the interval. Per source it applies only a strictly newer semver with a supported `apiVersion` and a matching id, streams the package to a temp file counting size and SHA-256 in the same pass, abandons on any mismatch, then probes the staged package (manifest valid, runtime loads, declared entry functions exist for declared capabilities; no network probe) before the store swap. A failed probe keeps the current version and records a redacted health error. Successful installs keep the previous version for `rollback`.
  - Kill switch: ids in a signed index's `disabled` list get `remotelyDisabled` set, are excluded from the registry, and refuse manual re-enable while still listed; removal from the list re-enables them on the next verified check. User data is untouched.
- **Out of Scope:**
  - The Sources UI and fingerprint-confirmation dialog (S11.7), publishing the official repo or generating its key (manual prerequisite in S11.7; S14 owns release publishing), unsigned/file installs (refused by design).
- **Acceptance Criteria:**
  - [ ] With a generated test keypair and fake transport: an unpinned key returns `NeedsConfirmation` with the test fingerprint and installs nothing; after pinning, the same index installs the fixture source.
  - [ ] A tampered payload, a bad signature, a size or SHA-256 mismatch, a downgrade/equal version, and an out-of-range `apiVersion` each leave the installed set byte-identical, with the staged temp file deleted.
  - [ ] A probe-failing update (script throws at load) keeps the current version and reports the redacted failure; a good update swaps in and `rollback` returns to the literal previous version.
  - [ ] The kill switch: a signed index listing the fixture id disables it from `enabled()`, manual set-enabled refuses while listed, and a later index without the id re-enables it.
  - [ ] Clock tests pin the throttle: a second automatic check inside 6 hours makes no fetch, the check at exactly 6 hours fetches, and a manual refresh inside the window fetches. A repo URL redirecting to a private host is refused before any install.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.extensions.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S11.6: Port LibGen, AudiobookBay and Z-Library to JavaScript packages (`step-s11-6-port-sources`)

- **Goal:** The three sources exist as reviewable JS packages with fixture parity against the Kotlin adapters they replace.
- **In Scope:**
  - Authoring home: `extensions/<id>/` at the repo root (`manifest.json` + `main.js` per source, the same files later published to `GoldRift/Librora-extensions`). A Gradle task in `:app` packages them deterministically (sorted entries, fixed timestamps) into `assets/seed-extensions/<id>.zip` plus a seed index with SHA-256 per package; `assembleDebug` runs it. No hand-committed ZIPs.
  - LibGen (`LIBGEN`): manifest hosts are the curated LibGen mirror host list (the static successor to today's SLUM-supplied mirrors, refreshed by repo updates); JS ports the search/detail/`get.php` resolution logic of `LibGenParser`/`LibGenSourceAdapter` onto the DOM bridge, trying hosts in manifest order. Search filter dimensions mirror the current adapter's declared dimensions.
  - AudiobookBay (`ABB`): hosts `audiobookbay.lu` and `www.audiobookbay.lu`; a `url` settings field `baseUrl` (default `https://audiobookbay.lu`, `allowedHosts` both) replaces `AbbBaseUrlProvider`; JS ports search, the `/abss/<slug>/` and `/audio-books/<slug>/` detail parsing and local magnet/info-hash resolution from `AbbParser`.
  - Z-Library (`ZLIBRARY`): manifest hosts are the curated mirror list; JS ports the card/book-page parsing and both download-link forms from `ZLibraryParser`, declares `challenge.powSha1`, extracts seed/byte-index/compared-bytes from the 503 page, calls `powSha1Solve`, applies `c_token`/`c_time` via `applyCookies`, and retries the fetch once; the browser-only DiamWall tier and any unsolved challenge return the typed `blocked` outcome. Provisional identity (`HashType.NONE`, `sourceRef` = book id) is unchanged.
  - Conformance harness: a test installs each packaged seed ZIP into a fake store behind a fake transport that serves the existing committed fixtures by URL path, then runs the S5/S3-era literal expectations through the real QuickJS runtime. The fixture HTML files under `app/src/test/resources/fixtures/` stay; the SLUM fixtures are deleted in S11.7, not here.
- **Out of Scope:**
  - Deleting the Kotlin adapters, SLUM code or mirror preferences (S11.7), the Sources UI (S11.7), Anna's Archive/WeLib (§12), any change to TorBox or the download engine.
- **Acceptance Criteria:**
  - [ ] LibGen parity: the search fixture yields the same literal items as the current parser tests — title, author, MD5 and the `EBOOK:MD5:<literal>` contentKey — and detail + `resolveDownload` return the fixture's `get.php` link on a manifest host.
  - [ ] ABB parity: search/detail fixtures (including the `/audio-books/` alias) yield the literal info hash, and `resolveTorrent` returns it so the host builds the same magnet string the Kotlin tests pin.
  - [ ] Z-Library parity: fixtures yield the literal provisional key `EBOOK:SOURCE:ZLIBRARY:<book id>` and metadata; the 503 fixture solves through `powSha1Solve` with the literal DiamWall answer and replays with `c_token`/`c_time` applied host-side; the browser-only fixture returns `Blocked` with no solve attempt and no cookie set.
  - [ ] The Gradle packaging task is deterministic: two consecutive `assembleDebug` runs produce byte-identical seed ZIPs, asserted by hashing the asset in a test or task output.
  - [ ] No Kotlin adapter, parser or MirrorSource code changes in this step; parity is proved against them, not by editing them.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.extensions.*' --tests 'com.goldrift.librora.data.sources.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S11.7: Sources UI, seed install and adapter/SLUM cutover (`step-s11-7-sources-ui-cutover`)

- **Goal:** A user manages repos and sources in Settings, a fresh install seeds the three sources, and the Kotlin adapter stack is gone.
- **In Scope:**
  - Seed install at startup (`LibroraApplication`, beside the reconciler launch): when the store has no seed marker, install the embedded zips after SHA-256 verification against the packaged seed index and set the marker (`seedVersion` in DataStore). A source the user later removes is never resurrected, because the marker prevents reseeding. Manual prerequisite before this step closes: the `GoldRift/Librora-extensions` repo exists with the official ECDSA key generated (private key only in that repo's CI secrets, never in this repo), the three S11.6 packages published there, and the official fingerprint constant set from its public key.
  - `ui/sources` Sources section inside Settings (the `SettingsRoute` pattern): Repositories (add by URL -> fetch -> fingerprint confirmation dialog on `NeedsConfirmation` -> pinned; remove; Refresh now) and Installed sources (manifest name, id, version + apiVersion, origin, `SourceState` health, enable switch refused with its reason while remotely disabled, per-source settings fields rendered from the schema, Remove behind a confirm that deletes only package files, Roll back when a previous version exists). `SourcesViewModel` is created in `LibroraApp` beside the Settings ViewModel and faked in tests. Search source chips and labels come from manifests (the `search_source_*` string resources and enum label mapping are deleted; library provenance for a removed source falls back to its id string). E-ink branch: static rows, 56dp targets, simple dialogs only.
  - Deletions: `data/sources/libgen`, `data/sources/abb`, `data/sources/zlibrary` (including the Kotlin `DiamWallSolver`, whose algorithm now lives behind the S11.3 bridge with its fixture tests carried over), `data/sources/mirror` (SLUM catalogue, parser, store, selector, preferences), `MirrorPreferencesRepository` and its DataStore keys, `AbbHostPolicy`/`AbbBaseUrlProvider`, the per-source Hilt modules and the `Set<SourceAdapter>` multibindings, `SourceIdHostResolver`'s enum map, and the SLUM fixture set. `LibroraApplication`'s catalogue warm-up launch goes with them.
  - Spec sync in the same step: §2 (sources/backup rows where they describe adapters), §3.1 package list, §3.3 (replaced by the extension/bridge contract), §3.4 (SLUM deleted; extension hosts replace it), §3.6 (PoW bridge), §4 (Sources screen), §5 (extension contract tests replace per-source parser ownership), §8 DoD source bullets and §12 (three seed extensions; Anna/WeLib still deferred), plus `AGENTS.md` architecture invariants for sources/mirrors. No step, criterion or DoD bullet may keep claiming a Kotlin adapter or SLUM path.
  - Settings screenshot goldens re-recorded with the Sources section in normal and e-ink, and Search goldens where labels changed.
- **Out of Scope:**
  - A store/browse catalogue screen, onboarding source/repo steps, unsigned installs, updating the official repo from this repo's CI (S14), the deferred WebView path (§12).
- **Acceptance Criteria:**
  - [ ] ViewModel tests with fakes: adding a repo surfaces the fingerprint confirmation and pins only on confirm; enable/disable writes `SourceState`; an invalid settings-field value (foreign ABB base URL) refuses visibly and persists nothing; remove deletes the package and keeps the fixture `AssetSource` row; remotely-disabled refuses re-enable with the repository reason.
  - [ ] Grep proof: no `SlumMirror`, `MirrorService`, `LibGenSourceAdapter`, `ZLibrarySourceAdapter`, `AbbSourceAdapter`, `open-slum.org` or `MirrorPreferencesRepository` reference remains in `app/src/main`, and the deleted directories are gone.
  - [ ] Fresh-store startup installs exactly the three seed sources in legacy order and `SourceRegistry.enabled()` reports `LIBGEN`, `ZLIBRARY`, `ABB`; after removing one and restarting, it does not come back.
  - [ ] The full unit suite, `verifyRoborazziDebug` and `assembleDebug` pass with the multibindings deleted; search, download-resolution and degraded-source tests run against extension adapters.
  - [ ] Manual on device: fresh install searches LibGen with no repo added; Settings > Sources shows the three seed sources with versions; add the official repo URL, confirm its fingerprint, Refresh, and see an update apply (or the up-to-date state); disable LibGen and confirm Search no longer queries it; on e-ink, tour the same section statically.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.sources.*' --tests 'com.goldrift.librora.ui.settings.*' --tests 'com.goldrift.librora.ui.search.*' --tests 'com.goldrift.librora.ui.screenshot.*' --tests 'com.goldrift.librora.data.extensions.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:verifyRoborazziDebug`
  - `./gradlew :app:assembleDebug`

## Phase 8 — S12: Hardening, S13: Device matrix and contract tests

Most of this phase proves what earlier phases built. The manifest already carries `allowBackup="false"` and `usesCleartextTraffic="false"`, `Redactor` is already applied at the known sinks, the FGS quota paths already exist, and 127 test files already cover much of §5. What is missing is end to end proof, the WorkManager reconciler deferred from S7, and the tests and goldens §5 lists that no step has pinned yet.

Decisions from planning this phase:

- Redaction proof is one sentinel sweep across every persisted surface, with holes fixed at their sink. No defensive redaction layer is added at the Room boundary.
- The WorkManager worker reconciles downloads only. It never starts the foreground service and never polls TorBox. Extension updates and app update checks stay at process start.
- Every existing screenshot golden gains a dark twin. Dynamic color captures are skipped: Robolectric has no device palette, so they would pin nothing real. E-ink has no dark variant because e-ink wins inside the theme.
- The manual device matrix stays as manual taps in step criteria. No separate matrix document and no `androidTest` source set are created in this phase.
- Legal and failure handling is an audit that fixes what it proves, including syncing the stale encrypted backup wording in §2, §3.11 and §3.13 to the S10 plain ZIP decision.

### - [x] Step S12.1: Redaction sentinel sweep (`step-s12-1-redaction-sweep`)

- **Goal:** No fixture secret exists in any persisted field, settings value or backup export, proven end to end through the public write paths.
- **In Scope:**
  - A sentinel sweep test seeds every free text field through the producers that write it: `Work` fields (title, sortTitle, author, narrator, description, coverUrl, language, publisher, metadataJson, metadataSource) via `AddToLibrary`, `AssetSource` sourceRef/sourceUrl/hashValue via `AddToLibrary` and `AssetMergeRepository`, `DownloadJob` errorCode/errorMessage/etag/lastModified via the download and TorBox error paths, `SourceState` lastError/health/parserVersion via `SourceStateRepository`, `InstalledExtension` name/origin/manifestJson via the extension store, `Tag` name, `SearchHistory` query/filters, the settings snapshot including `pendingUpdateManifestJson`, and backup import rows. Hash fields stay as they are: a content hash or info hash is a public identifier (§3.9), not a secret, so the sweep asserts the sentinels are absent, not that identifiers vanish.
  - Sentinels, each a literal fixture value: a TorBox API key, a presigned `requestdl` URL with its `token=` parameter, an `Authorization: Bearer` value, a `c_token=/c_time=` cookie pair, and a generic `?token=`/`api_key=` URL.
  - Surfaces asserted after the writes: every Room table read back through its DAO, the DataStore snapshot, the encrypted secret storage payload, a backup export's `metadata.json` and file entry names in every mode that carries metadata, rows re-imported from that export, and extension `log` output captured at the bridge.
  - Known audit targets, proved or fixed at the sink in this step: `Work.coverUrl`, `metadataJson` and `description` are written verbatim from `SourceItem` in `AddToLibrary` and only redacted at backup export; `AssetSource.sourceUrl` is written verbatim there but redacted in `AssetMergeRepository`; `BackupImporter` reads `metadataJson` verbatim while the exporter redacts it; `InstalledExtension.origin` and `manifestJson` come from a repo and a manifest. A fix is `Redactor` at that sink, matching the existing pattern, with the literal redacted value pinned in the producer's test file.
- **Out of Scope:**
  - A redaction layer at the DAO boundary (decided against above), removing legitimate hash identifiers or page URLs, a log export feature (no log system exists), encrypting the backup (plain ZIP stands, S10).
- **Acceptance Criteria:**
  - [ ] The sweep fails if any sentinel appears in any asserted surface, and passes on the final tree. Reverting any one sink fix turns it red again, proved during development for at least the `AddToLibrary` writes.
  - [ ] Each hole the sweep proves is fixed at its sink with a literal expected value in that producer's existing tests; a target that already redacts gets a pinning assertion instead of a change.
  - [ ] The backup export assertion covers the TorBox key structurally: the exporter takes no key store, and the sweep proves the fixture key is absent from the ZIP bytes in METADATA_ONLY and BOTH modes.
  - [ ] Existing `RedactorTest`, `TorBoxApiKeyStoreTest` and backup tests pass unchanged in intent (assertions may grow, none are weakened).
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.core.security.*' --tests 'com.goldrift.librora.domain.library.*' --tests 'com.goldrift.librora.data.extensions.*' --tests 'com.goldrift.librora.data.torbox.*' --tests 'com.goldrift.librora.data.download.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S12.2: Manifest, TLS and SSRF proof (`step-s12-2-manifest-tls-ssrf`)

- **Goal:** The manifest hardening §3.13 requires and the SSRF rules for every network entry point, extension hosts included, are pinned by tests instead of assumed.
- **In Scope:**
  - A JVM test parses `app/src/main/AndroidManifest.xml` and pins: `allowBackup="false"` and `usesCleartextTraffic="false"` on `<application>`, `MainActivity` as the only exported component (the launcher), `UpdaterInstallReceiver` and `DownloadService` not exported, and no network security config carrying a cleartext exception. The parser is also tested against mutated manifest strings (backup allowed, cleartext on, a second exported component) so the proof cannot pass on a vacuous parse. No manifest attribute change is expected, and no `networkSecurityConfig` file is added: the cleartext flag is the control.
  - TLS/SSRF surface enumeration, each pinned with a refusal test where one is missing: the extension `fetch` bridge (manifest host allowlist on the first hop and every redirect hop, `SourceUrlValidator` full validation including the fake-DNS private/loopback/link-local resolution path), `resolveDownload` host revalidation in `ExtensionSourceAdapter`, the manifest host rules in S11.2 (private IP literals and `localhost` refused at install), the signed repo transport and its `RepoUrlPolicy`, the updater transport and its redirect allowlist, the download transport (resolved links are HTTPS before the engine sees them), and cover loading (HTTPS only, S8.3). An `http://` URL is refused at every one of these surfaces.
  - Every `validateStructure` call site is classified: offline-only uses (backup import restoring an ABB base URL, manifest host checks that never fetch) stay and are named; any call site that gates a network fetch while skipping DNS resolution is upgraded to full `validate` or recorded as a proven hole and fixed here.
- **Out of Scope:**
  - Connection level address pinning against DNS rebinding between validation and connect (the pre-flight check is the built design), certificate pinning for scraped sites (§3.13 forbids it), any new transport.
- **Acceptance Criteria:**
  - [ ] The manifest test passes on the real file and fails on each mutated string it is fed; a grep of the final manifest shows the two literal attributes and no other exported component.
  - [ ] Every enumerated surface has a test pinning its refusal of `http://`, a foreign host, and (where DNS applies) a name resolving to a private or loopback address through the fake `DnsResolver`.
  - [ ] The `validateStructure` classification is recorded in the step's commit evidence: each call site named offline-only or upgraded, with a test for any upgrade.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.core.network.*' --tests 'com.goldrift.librora.data.extensions.*' --tests 'com.goldrift.librora.core.updater.*' --tests 'com.goldrift.librora.data.download.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S12.3: WorkManager periodic reconciler (`step-s12-3-workmanager-reconciler`)

- **Goal:** A killed app still reconciles download rows and `.part` files within 15 minutes, without ever starting the foreground service.
- **In Scope:**
  - WorkManager joins the catalog: a `work` version and `work-runtime-ktx` library in `gradle/libs.versions.toml`, wired into `app/build.gradle.kts`, plus the Hilt worker integration artifact the chosen pattern needs. The version must support compileSdk 37.
  - `DownloadReconcileWorker` in `data/download` (`@HiltWorker`, `@AssistedInject` with the context and `DownloadReconciler`): `doWork` calls `reconcile()` once and does nothing else. Success is `Result.success()`, a thrown failure is `Result.retry()`. `LibroraApplication` implements the `Configuration.Provider` the Hilt worker factory needs, beside the existing startup launches.
  - One schedule source of truth: a small constants holder (unique work name, 15 minute interval, `ExistingPeriodicWorkPolicy.KEEP`) used by both the enqueue site and the tests. `LibroraApplication.onCreate` enqueues it as unique periodic work, so repeated launches keep the existing schedule. No constraints: reconciliation is local work and needs no network.
  - The worker reuses `DownloadReconciler` exactly as startup does (S8.5 form: no document deletion). Interrupted jobs park back to QUEUED with offsets intact only where the `.part` file exists; the worker never starts them.
- **Out of Scope:**
  - Starting or resuming downloads (the foreground service on a user action stays the only start path), TorBox polling or cache refresh, extension and app update checks (process start, S10.7/S11.5), expedited work, any interval below the 15 minute floor.
- **Acceptance Criteria:**
  - [ ] Worker tests with a fake reconciler: one `doWork` calls `reconcile()` exactly once and returns success; a throwing fake returns retry; nothing in the worker references `DownloadService`, a service starter, or `TorBoxJobManager` (grep proof).
  - [ ] The schedule test pins the literal unique name, the 15 minute interval and the KEEP policy, and the enqueue site in `LibroraApplication` reads those same constants.
  - [ ] `assembleDebug` resolves the Hilt worker factory wiring and the merged WorkManager initializer from the library.
  - [ ] Manual on device: start a download, force-stop the app mid-transfer, and confirm within one 15 minute period (or at next launch, the S4 startup path) that the row parks to QUEUED with its offset, the orphan `.part` state agrees with the row, and no service starts on its own. Repeat with the library folder revoked and confirm assets read MISSING, not FAILED.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.download.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S12.4: Legal notices, failure handling audit and spec sync (`step-s12-4-legal-failure-audit`)

- **Goal:** The legal wording §3.13 requires is what the app shows, no failure path swallows an error or surfaces an unredacted message, and the spec stops describing an encrypted backup the app does not ship.
- **In Scope:**
  - Legal audit against §3.13 and §4: the onboarding `legal_notice_body`, the Settings sources and credits dialog, and the open source licenses dialog. Required elements, each pinned by a literal assertion on the string or dialog content: Librora hosts and serves no content, the sources are third party and unaffiliated, and the user is responsible for what they download and for the law where they live. Missing copy is fixed in `res/values/strings.xml`. The acceptance gate is unchanged: only the legal notice blocks entry (S10.3).
  - Failure audit: every `runCatching` and `catch` in `app/src/main` is enumerated and classified in the step's commit evidence as (a) intentional best effort at startup where rows stay consistent (`LibroraApplication` launches), (b) mapped to a typed or redacted outcome the user sees, or (c) a proven hole (swallowed error, unredacted message reaching Room or UI, infinite retry), fixed here with a failing test first. Already built paths are pinned only where a pin is missing: FGS quota spent and starter refused (S4/S7), storage full before start, SAF revoked mid-download, Room failure after the SAF write.
  - Spec sync, limited to the backup contradiction: the §2 Backup row, the §3.11 Backup bullet and the §3.13 encrypted backup bullet are rewritten to the S10 decision (plain ZIP container, `formatVersion` 1, TorBox key never exported because the exporter takes no key store, mode and merge rules in S10.4). No other §3.11 staleness is touched here.
- **Out of Scope:**
  - Encrypting the backup or adding a passphrase, README or release legal pages (S14), new error UI beyond a proven hole, any change to when onboarding shows.
- **Acceptance Criteria:**
  - [ ] Literal assertions pin the four required legal elements in the onboarding copy and the unaffiliated third party wording in the Settings credits dialog; any copy change re-records the affected onboarding or Settings goldens in the same commit, and `verifyRoborazziDebug` is green without recording.
  - [ ] The catch site enumeration matches a grep of `runCatching`/`catch` in `app/src/main` with zero unclassified sites; each proven hole has a test that fails without its fix and passes with it.
  - [ ] Grep proof: no `encrypted` backup wording remains in §2, §3.11 or §3.13, and the replacement text names the plain ZIP container and the structural TorBox key exclusion.
  - [ ] Manual on device: read the onboarding legal section on a fresh install and confirm all four elements; deny notifications, start a download, and confirm controls still work from the Downloads screen (the S7 path this audit re-pins).
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.onboarding.*' --tests 'com.goldrift.librora.ui.settings.*' --tests 'com.goldrift.librora.data.download.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:verifyRoborazziDebug`
  - `./gradlew :app:assembleDebug`

### - [x] Step S13.1: Section 5 contract gap tests (`step-s13-1-contract-gaps`)

- **Goal:** Every §5 contract and engine case gains a test exactly where the existing suite does not already pin it, inventoried instead of duplicated.
- **In Scope:**
  - An inventory maps each §5 bullet (fixtures, TorBox contracts, updater and PackageInstaller, ABB and seed extension conformance, SSRF, engine resume/verification/merge cases, backup round trip) to the test class that pins it today. The inventory is recorded in the step's commit evidence. Gaps are filled at the public seam with the red before green rule; covered bullets are left untouched.
  - Expected gap families to verify during the step, not assumed: TorBox create at the 60 per hour limit (429 and 402 user facing outcomes), the cold BTIH cache `find_by_hash` path, `requestdl` token parameter shape, backup restore of SAF URI semantics, the FGS quota exhausted Resume affordance, and notification denied downloads staying controllable. Seed extension conformance runs against the real packaged seeds through QuickJS (S11.6 harness) and is re-run here, not rewritten.
  - Fixture provenance: every folder under `app/src/test/resources/fixtures/` carries a `README.md` with origin and trimming notes; a missing one is added from the capture history, without altering fixture bytes.
- **Out of Scope:**
  - Duplicating coverage that exists, live network tests, an `androidTest` source set, load or performance benchmarks, PackageInstaller signer enforcement (the system installer is the authority, §3.12; it is exercised only by a signed release in S14).
- **Acceptance Criteria:**
  - [ ] The inventory accounts for every §5 bullet as covered (named test class) or gapped (named new test); no bullet is silently skipped.
  - [ ] Each new test fails before its production change and passes after; no existing assertion is weakened or deleted to make room.
  - [ ] Fixture folders each carry provenance, and `git status` shows no fixture HTML byte changes.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.data.torbox.*' --tests 'com.goldrift.librora.data.extensions.*' --tests 'com.goldrift.librora.data.download.*' --tests 'com.goldrift.librora.core.updater.*' --tests 'com.goldrift.librora.domain.library.*'`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S13.2: Dark theme and missing state goldens (`step-s13-2-dark-goldens`)

- **Goal:** Every screen and every distinct UI state the code produces is pixel pinned in light, in dark, and in e-ink where a variant exists.
- **In Scope:**
  - `ScreenshotCaptureTestBase` gains a `darkTheme` parameter (default false) passed to `LibroraTheme`; e-ink captures pass false because e-ink resolves to its own scheme regardless of mode (S9.1/S10.1), so there is no e-ink dark twin.
  - Every existing normal mode golden gains a dark twin with the same fixture and capture size: 10 normal mode captures today, so 10 new dark images; the 13 e-ink captures are unchanged. Fixture states are the S9.2 literals reused, not new ones.
  - Missing state captures, each a UiState the code already produces, built as literal fixtures in the S9.2 pattern with `coverUrl = null`: Search with blocked, rate limited and failed source rows; Downloads with a FAILED row and the empty state; Library empty, filter matching nothing, and an imported Work row; Work detail unavailable; Settings populated (saved TorBox key state, accessible folder copy, installed sources rows including a remotely disabled one, which today's Settings golden renders from an empty `SourcesUiState`); the update available dialog; onboarding with folder and key already saved. The expressive and e-ink branches of a screen share one composable, so a state captured in normal mode also gets its e-ink twin where the screen has one.
- **Out of Scope:**
  - Dynamic color captures (decided above), restyling any screen, device screenshots, goldens for states no UiState produces today.
- **Acceptance Criteria:**
  - [ ] A dark twin exists for every normal mode golden and shows its fixture's literal content, not a blank or error frame; verification passes twice in a row without recording.
  - [ ] Changing one dark fixture literal (for example the Library title) fails verification with a diff image, and reverting it restores green, proved for one named dark capture.
  - [ ] Existing light and e-ink golden files are byte unchanged: the diff adds the base class parameter, new capture tests and new PNGs only.
  - [ ] No capture performs a network load: every fixture cover is null.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest --tests 'com.goldrift.librora.ui.screenshot.*'`
  - `./gradlew :app:verifyRoborazziDebug`
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:assembleDebug`

### - [x] Step S13.3: Manual device matrix (`step-s13-3-device-matrix`)

- **Goal:** The §5 manual matrix is run where a device exists and honestly marked not run where one does not, with failures recorded instead of claimed away.
- **In Scope:**
  - Devices, each a row of manual taps in this step's criteria: Boox on Android 11, Boox on Android 13 or 16, Meebook, a normal phone, and an API 26 emulator. A row with no available device is marked not run with the reason; no row is marked pass without device evidence.
  - Scenarios per device as applicable: launch with no Google Play Services, airplane mode search and download failure then retry, slow network partial results arriving before the slowest source, storage full, revoked SAF folder, expired TorBox link re-resolution, invalid TorBox key refused at save, TorBox account at its active limit showing queued counts, AudiobookBay unreachable reporting a typed failure, a browser only Z-Library mirror reporting blocked, the dataSync quota or `onTimeout` path parking progress with Resume offered, notifications denied with Downloads controls working, and the S9.3 e-ink tour (mode switches live, static percent text, grayscale cover, no ripple or animation).
  - Results are recorded by updating this step's criteria in `ROADMAP.md` on the step branch: each scenario reads pass, fail, or not run, with the device and date. A failure found here stops the step and is recorded; the fix is a follow-up step, not a silent edit inside this one.
- **Out of Scope:**
  - Code changes, an `androidTest` harness, claims about devices nobody ran, the signed release updater pass (S14).
- **Acceptance Criteria:**
  - [ ] Every device row and scenario carries an explicit pass, fail or not run mark with device and date; zero rows are left blank or claimed on emulator evidence alone where the row names real hardware.
  - [ ] Each fail names the observed behavior and the follow-up it needs; the step closes with those recorded, not fixed inline.
  - [ ] The JVM tree stays green: the full unit suite, Roborazzi verification and `assembleDebug` pass with only `ROADMAP.md` evidence changed.
  - [ ] Manual on device: the taps above are the verification for this step; nothing in it is run by the step itself.
- **Verification:**
  - `./gradlew :app:testDebugUnitTest`
  - `./gradlew :app:verifyRoborazziDebug`
  - `./gradlew :app:assembleDebug`

- **Results (2026-12-13, recorded on `step-s13-3-device-matrix`):** No code changed in this step. Every device row and scenario below carries an explicit mark; emulator taps are recorded as scoped emulator evidence only and are never a pass for a row naming real hardware. Acceptance sub-boxes stay unticked for the orchestrator after merge.
  - Device inventory checked on 2026-12-13: `adb devices` shows only `emulator-5554` (state `device`). Props: SDK 37, release 17, model `sdk_gphone64_x86_64`, fingerprint `google/sdk_gphone64_x86_64/emu64xa:17/CE2A.260420.019/15611780:userdebug/dev-keys`. Google Play Services is present on this image (`com.google.android.gms` and `com.android.vending` installed). AVDs present: `Medium_Phone_API_37.0`, `Television_720p`. System images installed: `android-36` (tv), `android-37.0` (`google_apis`, `google_apis_playstore`), `android-37.2` (`google_apis_playstore_ps16k`). No API 26 AVD or system image, and no Boox, Meebook, or physical phone attached.
  - Device rows:

    | Device row | Mark (2026-12-13) | Reason / prerequisite |
    | --- | --- | --- |
    | Boox on Android 11 | not run | No Boox attached; `adb devices` shows only `emulator-5554`. |
    | Boox on Android 13 or 16 | not run | No Boox attached; the installed `android-36` tv and `android-37.x` images are not a Boox device and are not recorded as one. |
    | Meebook | not run | No Meebook attached; `adb devices` shows only `emulator-5554`. |
    | Normal phone | not run | No physical phone attached; `adb devices` shows only `emulator-5554`. |
    | API 26 emulator | not run | No API 26 AVD or system image installed; none was downloaded or created in this step (creating one is a follow-up if wanted). |

  - Scenarios (applicable per device; none was run on a listed device row, so each is not run, with the exact missing prerequisite):

    | Scenario | Mark (2026-12-13) | Device | Reason / prerequisite |
    | --- | --- | --- | --- |
    | Launch with no Google Play Services | not run | none | Wrong image on the only attached device: `emulator-5554` is a `google_apis_playstore` image with `com.google.android.gms` present. No GMS-free device or emulator was available; never recorded as pass. |
    | Airplane mode search and download failure, then retry | not run | none | No seeded download or live search was set up to fail and retry in airplane mode. |
    | Slow network partial results arriving before the slowest source | not run | none | No throttled-network plus live-search setup was run. |
    | Storage full | not run | none | No filled-storage setup (device or emulator storage exhaustion) was prepared. |
    | Revoked SAF folder | not run | none | No seeded library folder/download was prepared to revoke mid-flow. |
    | Expired TorBox link re-resolution | not run | none | No TorBox account/API key and no seeded torrent with an expired link. |
    | Invalid TorBox key refused at save | not run | none | No TorBox account/key test was run against that save path in this step. |
    | TorBox account at its active limit showing queued counts | not run | none | No TorBox account at its active limit was available. |
    | AudiobookBay unreachable reporting a typed failure | not run | none | No network manipulation (host blocking / unreachable-host setup) plus live extension run was set up. |
    | Browser only Z-Library mirror reporting blocked | not run | none | No browser-only Z-Library mirror was selected or exercised live. |
    | dataSync quota or `onTimeout` path parking progress with Resume offered | not run | none | No long-running download or quota-exhaustion setup was run. |
    | Notifications denied with Downloads controls working | not run | none | Needs a seeded download with notifications denied and control taps from Downloads; not set up on any device. |
    | S9.3 e-ink tour (mode switches live, static percent text, grayscale cover, no ripple or animation) | not run | none | Full tour not exercised on any listed device and no e-ink hardware was attached. The API 37 emulator onboarding screenshot below shows the e-ink toggle and copy present; the toggle, percent text, cover, ripple, and animation checks were not run as a tour. |

  - Taps actually run on 2026-12-13 (scoped emulator evidence only, API 37 `emulator-5554`, debug APK `app/build/outputs/apk/debug/app-debug.apk`): `adb uninstall` + `adb install` reported `Success`; `adb shell am start -W -n com.goldrift.librora/.MainActivity` reported `Status: ok`, `LaunchState: COLD`, `TotalTime: 1081`; a `uiautomator dump` and an `adb exec-out screencap` (screenshot inspected visually; both kept outside the repo, not committed) show the fresh-install onboarding screen. The legal notice reads verbatim: "Librora does not host or serve any content. It helps you find files on third-party sources and downloads them at your request. Those sources are not affiliated with Librora. You are responsible for what you download and for following the law where you live." This evidences only that the app installs, cold-launches, and shows that onboarding legal copy on this API 37 Play-store emulator image. It is not a pass for any hardware row above, and it does not evidence launch without Google Play Services (GMS is present on this image).
  - Earlier owed manual taps, status on 2026-12-13: S12.3 force-stop mid-transfer (row parks to QUEUED with offset, `.part` state agrees, no service self-starts) and folder-revoked repeat (assets read MISSING, not FAILED): still not run; no seeded download was available to interrupt or revoke, and this step adds no new evidence for them beyond the S12.3 emulator Hilt/SUCCESS check already recorded there. S12.4 fresh-install legal read: partially covered, scoped to the emulator tap above (legal copy read on a fresh install on `emulator-5554` only; not a hardware pass). S12.4 notifications-denied downloads with Downloads controls working: still not run (same missing seeded download as the notifications scenario row).
  - Failures observed: none. No scenario produced an observed failure to record; every unrun row above is not run for the named prerequisite, not passed.

## Phase 9 and later

Contracts are expanded into the format above just before the phase starts. Until then this is a scope outline.

- [ ] **S14 — Release.** §3.15 workflow, `latest.json`, checksums, GitHub release and Obtainium instructions, including publishing the official extension repo index/packages from `GoldRift/Librora-extensions` CI. This is also where a signed release first makes the S10 updater's install path exercisable end to end.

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

The three current sources run as seed JavaScript extensions (§3.3). TorBox is the only credentialed service. It is used only to turn an AudiobookBay magnet into a download. If no TorBox API key is set, the app copies the magnet or opens an external torrent client.

## 2. Settled decisions

| Decision | Choice |
| --- | --- |
| Identity | Librora, com.goldrift.librora |
| Distribution | GitHub Releases plus Obtainium plus the in-app updater; no Play Store, no F-Droid |
| Updates | latest.json manifest; one universal APK; SHA-256 and size checked in-app; PackageInstaller with system signer check |
| Android floor | minSdk 26, targetSdk 36, no Google Play Services |
| v1 scope | Download and keep the file; no built-in reader, audio player or collection management |
| Data model | Work to Asset to AssetSource; mediaType on Asset |
| Storage | SAF library folder plus app-private staging |
| TorBox | Port SignalBooks pipeline semantics |
| E-ink | Full profile, manual On/Off only |
| Secrets | Keystore-encrypted, redacted, excluded from backups |
| AudiobookBay | Full search plus detail plus local magnet |
| Sources | Seed JS extensions LIBGEN, ZLIBRARY and ABB now; Anna's Archive and WeLib deferred (§12) |
| Challenges | Native DiamWall 503 PoW through the host bridge now; the WebView-assisted path is deferred with Anna's Archive and WeLib (§12) |
| Search | Unified All, parallel fan-out, merge by media type and hash |
| Background work | Foreground dataSync service plus WorkManager reconciliation; no 30-second WorkManager polling |
| Stack | Single module, package-by-feature, Hilt, Room, OkHttp, Jsoup, Coil, DataStore, Navigation Compose, Material3 1.5.0 |
| Metadata | Source metadata plus optional cached OpenLibrary enrichment |
| ABB host | Declared in the ABB extension manifest; the baseUrl setting validates against allowedHosts |
| Backup | None in the app. allowBackup is false on every API level, the TorBox key never leaves the device, and there is no export or import to leak it |
| Source health | Manifest capabilities, source health, extension conformance tests |
| Credentials | None for Anna's Archive or Z-Library; TorBox API key only |
| TorBox auth | Authorization Bearer for API calls; token query parameter for requestdl; API key stored encrypted |
| TorBox multi-file | Show file list, pick one audio file; zip deferred to v2 |
| Tabs | Search and Downloads only |
| Downloads is the library | The Downloads tab shows active and failed jobs, then the downloaded files, one row per file with Open and Share. Tapping a row opens the book detail (cover, metadata, provenance, Open, Share, Copy magnet, Delete). A Clear action on the Downloaded header drops those rows and keeps the files in the folder, like a browser downloads page. No tags, no filters, no sort control, no import, no covers on rows |
| Books stored | A book lives in the Work/Asset tables as a consequence of downloading it; the UI never asks the user to manage a collection |
| Search cache | 10-minute in-memory only |
| E-ink mode choice | Manual On/Off in onboarding and Settings; default Off; no device detection |
| Localization | English strings externalized, ready for translation later |
| Import | None. Files reach the folder only through a download; the folder is never listed or scanned |

## 3. Architecture

### 3.1 Module and package shape

Single Gradle module, package by feature, to keep solo iteration fast. Split into modules only after the extension runtime and download engine stabilise.

Packages:

- core/model — Work, Asset, SourceRef, DownloadJob, enums
- core/database — Room entities, DAOs, migrations
- core/network — OkHttp client, host rate limiter, retry policy, user agent
- core/security — Tink/Keystore token store, redaction
- core/design — Material3 theme, e-ink theme, motion scheme, indication
- core/updater — GitHub release check, APK verification, installer
- data/extensions — extension store and registry, signed repositories and updater, per-source settings, QuickJS runtime and host bridges, DiamWallPowSolver
- extensions/ at the repo root — seed JS packages LIBGEN, ZLIBRARY and ABB, each manifest.json plus main.js
- data/torbox — TorBox client, job manager, file selection
- data/download — download engine, SAF writer, resume, verification
- domain/search — SearchOrchestrator, merge, dedupe, filters
- domain/library — add, merge and delete
- ui/search, ui/library, ui/downloads, ui/settings, ui/sources, ui/onboarding
- ui/eink — e-ink components (no device detection)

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

- SourceState: sourceId, enabled, health, lastError, lastSuccess, parserVersion
- SearchHistory: query, filters, lastUsedAt
- Settings in DataStore, not Room

**Dedup and merge rules**

- contentKey is the Asset identity: mediaType:MD5:<md5>, or mediaType:BTIH:<infohash> for a single-file audiobook, or mediaType:BTIH:<infohash>:<fileId> when one file is selected from a multi-file torrent. A provisional key is mediaType:SOURCE:<source>:<ref> and exists only until a canonical hash is available.
- One Asset per contentKey. Source occurrences live in AssetSource; the search and library UI merge by contentKey and show every AssetSource row as an "also on" chip.
- Merge transaction: if a canonical contentKey already exists, insert the new AssetSource row onto that Asset with isPrimary=0, retain the existing primary, and delete the provisional Asset in one Room transaction. If both sides already have a DownloadJob, keep the more advanced one (READY or COMPLETE beats queued; otherwise the newer) and cancel the other. Never update a UNIQUE contentKey into a value that already exists.
- Z-Library has no md5 on search pages, so it starts with a provisional key. After download, compute the file MD5, set fileMd5, and reconcile: if an Asset with the MD5 key exists, fold the AssetSource into it and delete the provisional Asset; otherwise promote the provisional Asset by writing the canonical contentKey.
- Audiobook promotion: an ABB asset starts as mediaType:BTIH:<infohash> from search/detail. When TorBox lists the files and the user selects one, keep that key for a single-file torrent; for a multi-file torrent promote to mediaType:BTIH:<infohash>:<fileId>, folding into an existing key if present. S3 has no TorBox yet, so the asset stays on the torrent-level key until selection.
- BTIH is not a file hash: it identifies the torrent metainfo. Audiobooks keep BTIH as the torrent-level canonical identity, with the selected file id when needed, and use the TorBox file size plus a format sniff plus the computed fileMd5 for integrity. Never claim the BTIH verifies the downloaded bytes.
- Never merge an ebook and an audiobook. If title and author strongly match, show an explicit "also available as audiobook" link, never a silent merge.
- Fuzzy matching only suggests; it never writes a merge.
- Filename: a downloaded file keeps the source's own name (path stripped, sanitized) with the format's extension, cap at 180 characters, numeric suffix on collision. When the source gives no usable name, fall back to Author - Title (Year).ext. No hash suffix: the filename is for the user, identity is the contentKey. Names the library invents for imports still carry the hash suffix.

### 3.3 Extension contract

A source is a JavaScript extension package: a ZIP with manifest.json and main.js. The manifest declares id, name, version, apiVersion, mediaTypes, ordered hosts, capabilities and pagination, plus optional validated settings fields. The host validates the manifest and the package before install.

Extensions run in QuickJS through ExtensionSourceAdapter. They call host bridges only: fetch and fetchText, parseHtml with queryAll, text, attr and html, cryptoSha1Hex, powSha1Solve, applyCookies, log, and the frozen settings object. The host validates every fetch URL against the manifest hosts and the shared URL policy, redacts output, and maps JS outcomes onto the SourceResult taxonomy: degraded, blocked, rate limited, refused and error stay distinct from empty. Every result carries provenance: source id, source URL, hash, format, size, cover, language and year. The orchestrator never invents metadata.

Capabilities come from the manifest: search, detail, resolveDownload, resolveTorrent and challenge.powSha1. The seed extensions are LIBGEN, ZLIBRARY and ABB (§12).

### 3.4 Hosts and repositories

There is no mirror catalogue. Each extension declares its ordered hosts in its manifest, and signed repository updates refresh the package, hosts included.

- The host validates every extension fetch against the manifest hosts: HTTPS only, no userinfo, standard port, and a DNS result that is not private, loopback or link-local. It revalidates every redirect.
- Repositories are signed. The app verifies the index signature before it applies an update, and the user confirms a new key fingerprint on first use (§4).
- The seed install ships LIBGEN, ZLIBRARY and ABB on a fresh install.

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

No extension or download path reclassifies a response on its own. The ChallengeDetector checks the cf-mitigated header, title markers, DDoS-Guard markers and DiamWall markers, and only treats 403, 429 and 503 as soft challenge candidates.

Strategies by source:

- Anna's Archive: DDoS-Guard. HTTPS only; never cleartext. If blocked, run a headless WebView, capture the rendered HTML, cache it for 10 minutes, and parse. If an interactive CAPTCHA appears, show the visible verification screen. Never replay cookies into OkHttp.
- WeLib: Cloudflare. Same WebView path. Without a usable solver, report the source as blocked.
- Z-Library: two distinct DiamWall tiers. The 503 tier is native: the extension reads the seed, calls the host bridge powSha1Solve (DiamWallPowSolver in data/extensions), sets c_token and c_time through applyCookies, reloads and retries once. The v2/513 tier is browser-only (307 self-redirect plus iframe/chl): use the WebView fallback or mark that mirror blocked and experimental. Never mix the two recipes.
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

- The user's simultaneous-download limit (1 to 3); one per source and one per host.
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

Modes: Off or On, chosen manually. Onboarding offers the choice on first run (default Off); Settings offers it later (S10). There is no device detection and no Auto mode: manufacturer/model allowlists miss new devices silently and cost upkeep, so detection was dropped. The stored default is Off.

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
- Sources: repositories with fingerprint confirmation, installed sources with enable, settings, remove and rollback, seed install (§4).
- Downloads: concurrency 1 to 3, Wi-Fi-only, notifications, storage folder, clear completed.
- E-ink: on/off, grayscale covers. No auto-detection. The stored `einkAlwaysOn` flag is wired or deleted here; it must not stay unread.
- Appearance: light/dark/system, dynamic color (off in e-ink), accent.
- Updates: check now, automatic daily check, download and install; latest.json is the stable channel.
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
- Set android:allowBackup="false" for every API level, not just dataExtractionRules on 31+. The independent in-app plain ZIP export is the only backup path.
- Never log the API key, cookies, Authorization headers, presigned requestdl URLs or any URL containing token or key. Treat a presigned URL as a secret even when the literal word token is absent.
- Apply the same redaction before persisting: AssetSource.sourceUrl holds only the page URL, DownloadJob.errorMessage is scrubbed, and backup/log export runs the same filter.
- Clear the WebView cookie jar after a challenge solve; do not rely on the app's cookie store as storage. A test must prove a simulated failure leaves no token or presigned URL in Room or in an export.
- No analytics, crash reporting, ads or telemetry.
- TLS only; no cleartext. Standard TLS, no pinning for scraped sites.
- SSRF guard: allowlist hosts from the extension manifest; refuse redirects to other hosts; never fetch an arbitrary user URL.
- Sanitize filenames; when v2 adds zip extraction, guard it against zip-slip.
- WebView only for challenge pages, never for arbitrary browsing.
- Legal notice on first run: no content is hosted, sources are third-party, the user is responsible for what they download and for local law.

### 3.14 Rate limiting

- Per-host token bucket: 1 request per second with burst 2; TorBox API 1 per second; ABB 0.5 per second.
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
- Downloads: active, queued, paused, failed; progress, speed, pause/cancel/retry; TorBox phase text; then the downloaded files with Open and Share, each row opening the book detail, with Clear emptying the list and leaving the files.
- Book detail: cover, metadata, provenance, Open, Share, Copy magnet, View in Downloads while a job is open or failed, Delete file and Delete book.
- Sources (in Settings): repositories and fingerprint confirmation, installed sources with enable, settings, remove and rollback, seed install, health and test.
- Settings: as above.
- E-ink variants of every screen: static, high contrast, no motion.

## 5. Testing

Fixtures:

- LibGen table layouts (li and legacy)
- Z-Library search cards, book page, DiamWall 503 page and browser-only v2 page
- AudiobookBay search and detail pages, including the /audio-books alias
- Extension manifest and package cases, including hostile private-IP and loopback hosts
- Anna's Archive and WeLib pages travel with their deferred sources (§12)

Contract tests:

- TorBox create: normal, queued, cached, failed, malformed, 429, 402; assert application/x-www-form-urlencoded and the magnet form field
- mylist pagination and bypass_cache; find_by_hash reuse for completed, cached and failed; BTIH cache hit and invalidation
- requestdl single file; token and presigned URL never logged or persisted
- controltorrent delete
- latest.json parse: valid, malformed, non-https, foreign host, bad sha256 length, zero or negative versionCode, minor or patch at 100, downgrade
- PackageInstaller statuses: pending user action, success, failure; size mismatch; sha256 mismatch; wrong signer or package id
- ABB extension detail, magnet builder, /audio-books alias; seed extension conformance tests run each seed package against the fixtures through the real QuickJS runtime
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
- Downloaded rows, Open and Share, book detail and delete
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

M6: book detail, open/share/delete and the downloaded list in Downloads.

M7: settings, source health, in-app updater.

M8: security hardening, redaction, device matrix, e-ink screenshots, release.

## 8. Definition of done

- A user can search the installed, enabled extensions, see partial results as they arrive, and open a result from any of them.
- A fresh install seeds LIBGEN, ZLIBRARY and ABB. In Settings the user manages repositories, confirms a new repository key fingerprint, and can enable, configure, remove or roll back an installed source.
- A LibGen ebook downloads directly, resumes and verifies.
- A Z-Library ebook downloads after the native DiamWall 503 solve, or reports blocked for the browser-only tier, or shows the host's refusal.
- Anna's Archive and WeLib are deferred: no step claims them (§12).
- An AudiobookBay result on a fresh install with no TorBox API key offers copy magnet or open external client.
- With a valid TorBox API key, the same result is created on TorBox with a form-encoded magnet, polled, linked, one selected audio file downloaded to the SAF folder, verified by size/format/fileMd5, and added to the library.
- The same audiobook is not created twice on TorBox; a failed torrent is deleted and a cached one is reused; a cold BTIH cache falls back to find_by_hash.
- The library merges by contentKey, folds the Z-Library provisional asset into an existing md5 asset when the hash is known, and never merges ebook and audiobook. Downloaded files keep their source name; content identity lives in contentKey, never in the filename.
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

- Anna's Archive and WeLib extensions, one manifest.json plus main.js each, plus their fixtures. Their search pages carry metadata; a download also needs the item page parsed for the file link.
- The WebView-assisted challenge path: a `ChallengePageFetcher` seam behind Android WebView, the visible verification Activity, the 10-minute HTML cache, per-host single-flight, the 5-second queue wait and the cookie-jar clearing rules in §3.6.
- The DDoS-Guard and Cloudflare tiers, which are the only reason that path exists today.
- The Z-Library DiamWall browser-only tier. It needs the WebView path, so those hosts report blocked and experimental. The native 503 tier does not depend on it.

Until a step implements them:

- The seed install provides the LIBGEN, ZLIBRARY and ABB extensions, subject to updates from signed repositories.
- The app calls itself a three-source client in the UI, the README and the release notes, not five.
- No step, acceptance criterion or DoD bullet claims an Anna's Archive or WeLib download.
- A challenge that needs a browser is reported as blocked with a retry, never as no results.
