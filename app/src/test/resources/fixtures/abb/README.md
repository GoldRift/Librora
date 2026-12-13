# AudiobookBay fixtures

Origin, recorded from this repository only: these files were introduced in commit
6970d9985a1a73d79341369ebe9ca64793b5b29e (2026-12-05, "feat(abb): parse AudiobookBay
search and detail pages and build magnets"). That commit message says: "Fixtures are
trimmed captures from the real site." No capture date, capture URL beyond what is
visible in the files, or pre-trim byte size is recorded in git history for this
folder, and none is invented here.

Consumed today by SeedExtensionConformanceTest (the packaged ABB seed in
extensions/ABB/, run through the real QuickJS runtime) serving fixture bodies for
host audiobookbay.lu: search.html in searchDetailAndAliasLiterals, detail.html in
detailViaAudioBooksAlias and resolveTorrentBothLevels. search_empty.html,
search_page2.html and audio_books_alias.html have no current consumer found by grep
of app/src/test (the Kotlin ABB parser tests that used them were deleted in the
extension cutover, 48d1067); they are kept as the recorded page shapes.

Per file (fixture size is the current file size, verifiable with wc -c):

## search.html (17464 bytes)
Purpose: AudiobookBay search results for "Lord Of The Rings Audiobook" (title visible
in the file), search cards linking to /abss/<slug>/. Kept markers: doctype/head
with that title, /abss/lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien/
links, pagination links (/page/2/?s=lord+of+the+rings ... /page/35/), closing
body/html tags. Appears trimmed: the introducing commit says trimmed captures;
exactly what was removed is not recorded.

## search_page2.html (17437 bytes)
Purpose: page 2 of the same search (title "..., Page 2"). Kept markers as above.
Same trimming unknown as search.html.

## search_empty.html (3915 bytes)
Purpose: search with no results (title "Zzzqqxxnotarealbook Audiobook", a nonsense
query visible in the file). Kept markers: head/title for that query. Trimming not
recorded beyond the introducing commit statement.

## detail.html (23688 bytes)
Purpose: one audiobook detail page, "Lord of the Rings (Complete Tolkien works) -
J.R.R Tolkien Audiobook M4B". Kept markers: the 40-hex info hash
6caa5c5a3e593c51d8a1ff836a5155b6302024e8 after "Info Hash:", which the seed and
the host magnet builder turn into AUDIOBOOK:BTIH:<hash>. Trimming not recorded
beyond the introducing commit statement.

## audio_books_alias.html (128 bytes, one line)
Purpose: the /audio-books/<slug>/ alias response shape. Whole content is a meta
refresh to https://audiobookbay.lu/abss/lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien/
Per the introducing commit, the live alias answers 301 with a meta-refresh body and
no Location header, so the seed canonicalises to /abss/ before requesting.
Nothing trimmed: the file is that single line.

## Not established
Exact capture dates, capture request URLs, and pre-trim sizes are not in this
repository's history for any file here. The seed JS (extensions/ABB/main.js,
ABB_BOOK_PATH_RE accepting both abss and audio-books) is the other evidence for
the alias and detail shapes, not a capture record.