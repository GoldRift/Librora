# Z-Library DiamWall fixtures

Z-Library serves two distinct DiamWall challenge tiers. Each fixture below covers one tier.
Every file here is a trimmed copy of a reference capture under `.ref/captures/`, which is
git-excluded. The unit tests read these files from the test classpath and never reach a real host.

## `diamwall_503.html`

Tier: DiamWall 503 JavaScript proof-of-work page. A client can solve this one natively, so it is
the tier the solver targets.

Source: `.ref/captures/zlib.html`, 9592 bytes, captured 2026-12-05 20:49:55.
Fixture size: 7553 bytes.

Kept verbatim:

- the doctype, head and `<title>Checking your browser ...</title>`;
- the whole first script element, including the inline js-sha1 library, the obfuscated config
  array `a0_0x2a54`, the rotation IIFE, the accessor, and the `while(!![])` brute-force loop that
  writes `c_token` and `c_time`;
- the `<div class="message">Wait a moment, checking your browser ...</div>` line.

Removed, because the decoration carries no protocol information:

- the `<style>` block with the spinner and keyframes CSS;
- the `<div class="spinner"></div>`;
- the inline `<svg>` logo path data;
- the trailing script that registers the `beforeunload` handler.

The script body is byte-identical to the capture. Nothing was re-indented, minified or cleaned up.

Markers that identify the tier: `<title>Checking your browser ...</title>`,
`JS_SHA1_NO_NODE_JS`, the `while(!![])` loop, the `c_token=` and `c_time=` string prefixes, and
`<div class="message">`.

Parsing facts for auditing the test literals:

- The rotation IIFE shifts the three-element config array 376 times. That is one left rotation, so
  `a0_0x4457('0x0')` is `c_token=`, `a0_0x4457('0x1')` is `array`, and `a0_0x4457('0x2')` is the
  seed `AD6778374B6B57852650BB5783467A6652CF4C94`.
- The comparison byte index is 10. The page takes `parseInt('0x' + seed[0])`, which is
  `parseInt('0xA')`.
- The candidate for counter `i` is SHA-1 over the seed concatenated with the decimal counter. The
  first counter whose digest has `0xb0` at byte 10 and `0x0b` at byte 11 is `97965`. Its digest is
  `c097568f7f9aee6d8203b00b2289e782d6ae6d99`.

## `diamwall_live_503.html`

Tier: DiamWall 503 JavaScript proof-of-work page, live capture. Same tier as
`diamwall_503.html`; this file exists so detector, parser and solver stay pinned to the page
mirrors serve now, not only to the 2026-12-05 capture.

Source: live `GET https://z-lib.gd/s/harry%20potter`, 9592 bytes, captured 2026-12-12 with the
app user agent. Nothing was trimmed; the file is byte-for-byte the response body. The pinned
seed, comparison index and solver answer are verified by independent SHA-1 computation in
`LiveDiamWallCaptureTest`.

## `diamwall_v2.html`

Tier: DiamWall browser-only page. Live hosts answer this tier with status 517. It cannot be solved
by the 503 recipe, so it drives the WebView fallback and the blocked or experimental mirror path.

Source: `.ref/captures/zlibrary_sk.html`, 710 bytes, captured 2026-12-05 20:49:55.
Fixture size: 710 bytes.

Nothing was trimmed. The file is a byte-for-byte copy of the capture.

Markers that identify the tier: `<title>Access Denied | DiamWall</title>`, a `dwid` cookie
assignment, and `<iframe src="/.well-known/diamwall/load/html/unusual.html">` with
`id="verification"`.

## Credentials

The `c_token`, `c_time` and `dwid` values in these fixtures are dead test values from a captured
page. They grant no access and they are not credentials. Nothing live was fetched to produce these
files.

## `search.html`

Source: `.ref/captures/wb_zlib.html`, 156642 bytes, a WayBack capture of `https://z-lib.gd/s/dune`
archived 2025-12-06 02:43:25 UTC.
Fixture size: 5070 bytes.

Kept verbatim:

- the doctype, `<html lang="en">`, `<title>dune: search on Z-Library</title>` and the charset,
  content-type, `X-UA-Compatible`, viewport and `title` meta lines;
- the `<body>` element with its classes, the `<a name="s"></a>` anchor, and the search form:
  `<form method="get" id="searchForm" action="/s/">` with the hidden `token` input and the
  `b-search-form` block holding `<input type="text" maxlength="200" name="q" id="searchFieldx"
  value="dune" ...>`;
- `<div id="searchResultBox">` with the first three `<div class="book-item resItemBoxBooks">`
  wrappers, their `counter` divs and their `z-bookcard` elements, including every attribute (`id`,
  `isbn`, `termshash`, `href`, `download`, `deleted`, `publisher`, `language`, `year`, `extension`,
  `filesize`, `rating`, `quality`, `contenttypeparam`) and the `img data-src`, `slot="title"`,
  `slot="author"`, `slot="note"` and `slot="extend"` children;
- the paginator: `<div class="paginator ">`, its `<noscript>` link
  `<a href="/s/dune?page=2">next page</a>`, and the `var pagerOptions = { ... }` script with
  `baseUrl: '/s/dune?page=%number%'`.

Removed:

- every archive artifact: `wombat.js`, `bundle-playback.js`, `ruffle.js`, the
  `__wm.init`/`__wm.wombat` script, the web-static banner stylesheets, `<base href="/web/...">`, the
  banner block and the `<!-- End Wayback Rewrite JS Include -->` comment;
- the dark-mode script, `zlibrary.js`, `z-cover.js` and every other script, including the
  `navigator.sayswho` shim and the `Config`/`CurrentUser`/`CurrentClientIP` block;
- every `<style>` block and stylesheet link, the header, footer and navigation, the logo and message
  blocks, the ads, the modal wrappers, the LiveInternet counter, the Cloudflare beacon,
  `<z-recommended-search>` and the booklist section;
- `searchModeTabs` and the advanced-search block inside the form;
- 97 of the 100 `z-bookcard` results. The dropped items repeat the three kept shapes, so the fixture
  keeps the first, second and third item and drops the rest.

The `#searchResultBox` closing `</div>` and the `</body>`/`</html>` tags sit below the cut in the
capture, so those closes are restored at the cut point to keep the fragment balanced.

## `book.html`

Source: `.ref/captures/wb_zlib_book.html`, 204173 bytes, a WayBack capture of
`https://z-lib.gd/book/11735659/e48a0d/dune.html` archived 2025-07-20 18:47:44 UTC.
Fixture size: 8844 bytes.

Kept verbatim:

- the doctype, `<html lang="en">`, `<title>Dune | Frank Herbert | download on Z-Library</title>` and
  the charset, content-type, `X-UA-Compatible` and viewport metas;
- the `application/ld+json` block with `"@type":"Book"`: `name`, `description`, `author` (name and
  `url`), `publisher`, `image`, `isbn`, `numberOfPages`, `datePublished`, `inLanguage` and the
  `review` object;
- `<div class="row cardBooks" data-spelling-suggest="true" data-book_id="11735659">` with
  `<div class="col-sm-3 details-book-cover-container">` and its `<z-cover ...><img src="..."></z-cover>`;
- `<div class="col-sm-9">` with `<h1 class="book-title" itemprop="name" style="line-height: 140%;">Dune</h1>`
  and `<i><a class="color1" title="Find all the author's book" href="/author/Frank Herbert">Frank Herbert</a></i>`;
- `<div style="font-size:10pt" id="bookDescriptionBox">` with the description markup;
- `<div class="bookDetailsBox">` with the `bookProperty` rows `property_categories`,
  `property_content_type`, `property_volume`, `property_year`, `property_publisher`,
  `property_language`, `property_series`, `property__file`, `property_user_tags`,
  `property_ipfs_cid` and `property_language_year`;
- `<section class="book-actions-container">` down to the
  `<a class="btn btn-default addDownloadedBook" href="/dl/11735659/6ed06d" ...>` anchor with its
  `data-book_id`, `isbn`, `rel` and `<span class="book-property__extension">epub</span>`.

Removed:

- the same archive artifacts as `search.html`, plus the dark-mode script, the `zlibrary.js`,
  `z-cover.js` and `zlibrary-startup-script.js` includes, the `navigator.sayswho` shim, the
  breadcrumb bar, the `CurrentBook`/`availableTags` block, the tooltip and rating scripts, the
  `<style>` blocks, the header, footer and navigation, the ad slots and the related-books shelf;
- the `WebSite` and `BreadcrumbList` `ld+json` blocks;
- the rating, paperback store dropdown and comment widgets inside the `cardBooks` row;
- the "Read Online" `reader-link` anchor, the "Add to My Library" dropdown, the other-formats and
  convert-to dropdown, the send-to widget, the uploader iframe and the comments;
- every inline script, including `new Book({...})`, `new BookRating(...)` and the
  `i18next`/`Config` block.

The "Read Online" link is removed on purpose: its query string carries `client_key` and `signature`
credentials. It does not appear in the fixture, not even redacted. The closes for `cardBooks` and the
actions container are kept at the cut point because the page's own closes for the dropped children
sat below it.

## URL unwrapping

Both fixtures unwrap the archived URLs into the URLs the site serves:

- `https://web.archive.org/web/<timestamp>/https://z-lib.gd/...` becomes `https://z-lib.gd/...`;
- `/web/<timestamp>/https://z-lib.gd/...` becomes the plain relative path the page uses, so the form
  action is `/s/`, the card links are `/book/<id>/<hash>/dune.html`, the card download attributes are
  `/dl/<id>/<hash>` and the book page download anchor is `/dl/11735659/6ed06d`;
- `https://web.archive.org/web/<timestamp>im_/https://s3proxy.cdn-zlib.sk/...` becomes
  `https://s3proxy.cdn-zlib.sk/...`, so every cover URL keeps its real host;
- the `schema.org` context, the author `url` in the `ld+json` block and the category link are
  unwrapped the same way.

Nothing else changed. No attribute, class, id or text node was edited and no tag or attribute was
invented. `grep -c 'web.archive.org'`, `grep -c '/web/2'` and `grep -c '<base'` all print 0 for both
files.

## Search path and pagination evidence

ROADMAP §10 requires the query path and the pagination form to come from the capture instead of
invention. `search.html` is that evidence:

- the captured page URL `https://z-lib.gd/s/dune` establishes `/s/<query>` as the query path;
- the form is `method="get" action="/s/"` with `name="q"`, so `/s/?q=<query>` reaches the same route;
- `pagerOptions.baseUrl = '/s/dune?page=%number%'` and the `<noscript>` link `/s/dune?page=2`
  establish `?page=N` as the pagination parameter;
- the parser and the adapter therefore build `/s/<query>` for page 1 and `/s/<query>?page=N`
  otherwise, which is the site's own canonical URL, and they do not invent a different route;
- the book fixture carries no `/dl/` response body. The only file links the captures offer are the
  card `download` attribute on the search page and the `addDownloadedBook` anchor on the book page,
  so `resolveDownload` accepts both link forms and prefers the card attribute when the fetched
  document carries a card for that book id.

A live-mirror confirmation was not possible inside this step. S5.2 forbids live-network tests and no
test reading these files reaches a real host, so the route and the pagination parameter are recorded
from the WayBack capture only. They are not confirmed against a live 503-tier mirror.

## Credentials in the search and book fixtures

The hidden `token` field is empty in the capture and stays empty here. Neither fixture holds a
`client_key`, a `signature`, a cookie or a session value. The only identifiers are the public book
id, the `termshash` values and the IPFS CIDs. Nothing live was fetched to produce these files.
