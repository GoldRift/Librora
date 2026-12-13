# LibGen fixtures

Origin, recorded from this repository only: these files were introduced in commit
ced09e3ffa0f49b6110a51e0f908d517bdbf2b4d (2026-12-05, "feat(libgen): parse LibGen li
and legacy search and detail pages"). That commit message says: "The fixtures are
trimmed captures of the real pages in .ref/captures, including the UTF-8 BOM on the
li search page." No per-file capture date, capture URL beyond what is visible in
the files, capture filename in .ref/captures/, or pre-trim byte size is recorded
in git history for this folder, and none is invented here.

Consumed today by SeedExtensionConformanceTest (the packaged LIBGEN seed in
extensions/LIBGEN/, run through the real QuickJS runtime): search_li.html in
searchLisFixtureYieldsKotlinLiterals, detail_li.html in
detailAndResolveDownloadReturnGetPhpLink, detail_legacy.html and ads_li.html in
legacyResolveThroughAds. detail_li.html is also served by
SourceDownloadLinkRefresherTest, DispatchDownloadLinkRefresherTest,
DispatchDownloadRequestSourceTest and SourceDownloadRequestSourceTest.
search_legacy.html and search_empty.html have no current consumer found by grep
of app/src/test (the Kotlin LibGen parser tests that used them were deleted in
the extension cutover, 48d1067); they are kept as the recorded page shapes.

Per file (fixture size is the current file size, verifiable with wc -c):

## search_li.html (28786 bytes)
Purpose: LibGen li-layout search table. Kept verbatim per the introducing commit:
the UTF-8 BOM at the start of the file. Visible markers: title "Library Genesis",
the li search form (formlibgen, action index.php), result rows with
get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe links and libgen.me/book/ mirror
badges, closing table/body/html tags. Appears trimmed: the introducing commit
says trimmed captures; exactly what was removed is not recorded.

## search_legacy.html (13399 bytes)
Purpose: legacy libgen.is-layout search table (form name=libgen action
search.php, visible query value "anderson aerodynamics"). Kept markers: the
legacy form and result table rows. Trimming not recorded beyond the introducing
commit statement.

## search_empty.html (7275 bytes)
Purpose: li-layout search page with no result table (recognisable page, empty
result). Kept markers: the formlibgen search form. Trimming not recorded beyond
the introducing commit statement.

## detail_li.html (3220 bytes)
Purpose: li-layout edition/detail page ("LG+: Dune - The official Marvel Comics
adaptation", visible title). Kept markers: Series/Title/Author(s) paragraphs and
get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe link, the download link the seed's
resolveDownload returns. Trimming not recorded beyond the introducing commit
statement.

## detail_legacy.html (8131 bytes)
Purpose: legacy-layout book page ("Library Genesis: Edward W Said - Orientalism",
visible title). Kept markers: cover link library.lol/main/F7D8DB14EB015FA886B0E4F7AA2F3CE7
(uppercase MD5) and the book metadata table. Trimming not recorded beyond the
introducing commit statement.

## ads_li.html (2850 bytes)
Purpose: li-layout interstitial/ads page carrying a get.php link
(md5=f7d8db14eb015fa886b0e4f7aa2f3ce7 visible in the file), used by
legacyResolveThroughAds to prove the seed hops through the ads page to the real
download link. Trimming not recorded beyond the introducing commit statement.

## Not established
Exact capture dates, per-file .ref/captures/ source names, capture request URLs,
and pre-trim sizes are not in this repository's history for any file here. The seed
JS (extensions/LIBGEN/main.js) is the other evidence for the li/legacy/ads shapes,
not a capture record.