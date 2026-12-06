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
