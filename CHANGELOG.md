# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project uses
[Semantic Versioning](https://semver.org/).

## [Unreleased]

### Known issues

- Cloudflare verification no longer stalls, but whether its checkbox passes
  on a phone is unconfirmed; see the [engine investigation](docs/ENGINE_SPIKE.md#40-verification-stall-and-automation-signals-2-november-2026).
- The page Copy button and manual text selection are reported broken;
  tracked separately in [#168](https://github.com/L-K-M/Combray/issues/168).

### Added

- Reader view has a Copy link action beside Show the page, and its own bar
  keeps the window's text size instead of growing with the reading zoom.
- Menu › Download video saves a video as an MP4 in Downloads without
  leaving the page. The media list also has a download button beside each
  video. Finite HLS streams include their separate audio; keep Combray
  open while downloading. Live streams, protected media and files over
  512 MiB are not supported.
- Long-press a web image and choose Download image to save it to Downloads
  without opening a tab. Android handles progress, completion and retries,
  including after Combray closes. This uses a new request without the page’s
  cookies or referrer; protected images may fail. `data:` and `blob:` images
  are not supported yet.
- Rich text editors show a caret, including empty fields. Words update as
  you compose them, and multiline editors keep the keyboard's newline key.
  Up/Down/Home/End and Shift+arrow selection work in focused editors.
- Tap a PDF link and read it: a top-level PDF opens in Combray's own
  viewer inside Servo, drawn by PDFium, with its pages one under another
  at the screen's width. The tab takes the PDF's own title when it has one,
  else its file name. Links in a PDF work for http, https, mailto and tel,
  and links to another page of it scroll there. Back returns to a PDF
  without downloading it again; after Android ends the app, a PDF opens on
  its first page. PDFs larger than 64 MB, damaged or password-protected
  ones show a message instead, and a PDF sent as an attachment opens in
  the viewer too. A PDF inside a frame still shows Servo's placeholder
  page. Find in page says a PDF cannot be searched yet, and its text does
  not reach Hister or reader view yet; Japanese, Chinese and Korean text
  without an embedded font is not drawn yet.
- Bottom controls gain Close tab, inline Reader/Stop and an instant Menu.
  Share moves into Menu; swipe up from Menu and release over an entry.
- ThemeContrastTest now also requires the five surface-container shades
  to step in brightness order in both schemes.
- The bottom bar hides while scrolling down and returns while scrolling up,
  on pages and in Reader. Editing and accessibility controls stay visible.
- Pull down at the page's top and release to reload. A progress ring shows
  when the pull is long enough; scrolling, pinching and page-owned drags stay separate.
- The bottom bar follows sideways swipes, with directional progress toward
  switching tabs, then springs back on release or cancellation.
- Play a page's audio or video in a fullscreen player after a tap. Media
  on your home network or tailnet plays from any page; this phone and
  link-local hosts stay closed to pages that are not on them.
- Pages that ask `canPlayType`, or list a `<source>` with a type, now get
  the formats the player reads — H.264/AAC MP4 and common audio — so their
  media is offered for Play instead of never loading.
- HLS playlists are claimed and played the same way: pages that pick HLS
  through `canPlayType`, X posts included, now reach the player, and the
  playlist and its segments fetch under the same network rules.
- Settings › About links the engine's exact source: the `L-K-M/servo`
  commit in `scripts/m0/servo-pin.sh`.
- Third-party notices for the Rust standard library (also shipped as
  `Rust-Licenses.html`), the NDK's libunwind and compiler-rt, and Servo's
  baked-in Public Suffix List, HSTS preload list and GATT blocklist.
- A bottom-first new-tab launchpad with Continue, ordered pinned links,
  frequent sites, hide/restore controls and direct Hister/Karakeep access.
  New tab has a persistent + button on Home, pages, the address editor and
  Find in page; local typing suggestions appear above the field.
- A site-check harness (`testing/sitecheck/`) that loads the pages you
  visit, from Hister, in a desktop Servo build and in headless Chromium,
  and ranks what breaks in Servo. A nightly task uses it to fix the
  engine, follow upstream Servo releases and move the engine pin. Its
  data stays on the machine that runs it. See docs/SITECHECK.md.
- More › Report this site sends a screenshot of the page, its address and
  title, your comment and the app, engine and Android versions to your
  own report service, queued until the service can be reached. A preview
  shows all of it and lets you leave out the screenshot, trim or edit the
  address and edit the title; nothing is sent until you tap Send. Set the
  service up in Settings › Site reports.
- A self-hosted report service (`services/site-reports/`) for Report this
  site. It runs with Docker Compose, stores the reports your phone sends,
  and lets Paseo list, read, claim and resolve them.
- Settings › Display › Show tab count: an optional counter on the tabs
  button, off by default. The choice persists across restarts.
- Long-press Recent to switch to the tab you used before this one (a tap
  still opens the list), and swipe sideways along the bottom bar to step
  through tabs in fixed creation order, without wrapping. Switching hides
  the keyboard, so typing does not reach the next tab's page.
- A quiet check beside the address when Hister accepts the current page.
  It means the server acknowledged the capture, not that search indexing
  finished.
- Long-press the address chip to copy the exact current tab URL to the
  clipboard, with an accessible "Copy address" action; a tap still opens the
  editor and a blank tab offers no copy action. Copied addresses are marked
  sensitive so Android 13+ redacts the system clipboard preview.
- Share sends the page's title with its address (as the share's subject and
  first line); sharing a link from the page's own menu keeps the address only.
- Reader view has a Contents button when the article has headings. It lists the
  sections and jumps to one, with heading semantics for TalkBack and bounded
  indentation on narrow screens.
- Swiping a tab row in Recent closes the tab, with the same Undo as its
  close button. History rows keep their explicit menu: removing a visit
  has no undo.
- Settings › Display › Appearance: follow the system, light or dark. The
  choice applies at once and keeps the system bar icons readable.
- Other apps can send to Combray: a shared link opens in a new tab, other
  shared text and web searches wait in the address editor, "Search with
  Kagi" in the text selection menu searches at once (unless the selection
  holds a password or a link with a token: that opens the address editor
  instead), and a "Save to Karakeep" share target saves a link after one
  confirming tap, without opening the browser. A shared link longer than
  32,768 characters is refused.
- Launcher shortcuts for New tab and Search history (Recent on Hister).
- Text size: More › Text size zooms every page from 80% to 150% with
  Servo's page zoom, so text rewraps to the screen. The choice is kept and
  applies to new tabs and to reader view.
- A bottom-left button jumps to the top when scrolling up or the bottom
  when scrolling down, on pages and in reader view. It moves above a
  snackbar instead of hiding under it.
- Find in page: More › Find in page opens a bar at the bottom that counts
  the page's matches, selects and scrolls to each in turn, and removes the
  selection when it closes.
- Pages follow the phone's dark theme: sites with dark styles, such as
  Kagi, render dark when the system is in dark mode, and switch when it
  changes.
- The new-tab page shows Combray's icon and up to six quick links: pins
  first, then sites visited most within the history retention period.
  Automatic links open the site's newest page. Credential-bearing addresses
  are left out.
- Page controls: `<select>` pickers, `alert`/`confirm`/`prompt` dialogs
  naming the asking site (with a way to block a page's repeated dialogs),
  and file upload through Android's document picker.
- Third-party notices in Settings › About: the engine's Rust crates and
  bundled C/C++ libraries, generated by `scripts/generate-notices.py`, and
  the Java/Kotlin libraries, checked and listed by the Licensee plugin.
- Long-press on a link or image: open in a new tab, copy or share the
  address.
- Long-press on a link: open it in the background, where it loads when you
  switch to it, or save it to Karakeep without leaving the page. Android 11
  and 12 now confirm a copied address.
- HTTP sign-in: a dialog naming the server asks for a username and
  password and warns on unencrypted connections. Combray stores no
  credentials; what Servo keeps is in `docs/ENGINE_SPIKE.md`.
- "Leave this page?" when a page you touched or typed into asks before it
  is left (`beforeunload`), so unsaved form text is not lost silently;
  pressing Back on the question stays. Servo 0.6.0 asks only when the page
  itself navigates (links, forms), on reload and on `window.close()`, not
  for a typed address, Back/Forward or closing the tab.
- Device check that the bottom bar, More menu and page dialogs keep 48dp,
  labeled touch targets at the narrowest width and largest font size.
- Local release signing through environment variables, with explicit validation
  of incomplete configuration and no committed signing material.
- APK build-script regressions in CI and SHA-256 sidecars for local builds.
- App icon master (`media-sources/icon.png`).
- Implementation plan, integration evidence, design reference, and
  documentation checks.
- Repository tooling ahead of the app: build, install, and release scripts;
  CI and tag-triggered release workflows; GLM code review; Dependabot.
- M0 engine spike: Servo v0.6.0 pinned with three patches, Combray's Rust
  bridge (`native/`), an Android test harness and fixture site (`spike/`),
  build and check scripts (`scripts/m0/`), and the results in
  `docs/ENGINE_SPIKE.md` and `docs/BUILDING.md`.
- The Combray app (`app`, `core`, `engine` Gradle modules): Servo tabs with
  durable logical state, bottom bar, address and Kagi search, unified Recent
  with local filter, retention and forgetting, external links, page-opened
  windows, and recovery after process death.
- Karakeep saves: protected credentials bound to their server, a durable
  outbox with fenced claims, retries and honest pending/saved/failed states.
- Hister: opt-in capture of rendered page text with exclusions, budgets and
  per-document ordering, plus explicit long-term search in Recent.
- Servo patch 0004: cookies and other profile state are written on request
  (and atomically), so logins survive Android killing the app.
- Device checks against the real engine (`scripts/check-app.sh`) with
  synthetic pages and fake services (`testing/fixtures/`).
- Internationalized host names show in Unicode only when they cannot
  imitate another site; other hosts show as punycode.
- Karakeep and Hister take plain `http://` addresses, with a warning in
  Settings about what travels unencrypted.
- A second address for each service, such as a Tailscale address for use
  away from home. Combray tries the address that last answered and
  switches only when the other cannot be reached, so a request is never
  sent twice.
- Settings › Local history: an option to close tabs unused for seven days.
- Reader view (More › Reader view): the page's article as plain text with
  links, found by Mozilla's Readability.js (Apache-2.0, vendored) inside
  the page and listed in the third-party notices.
- A Karakeep scope in Recent: the newest bookmarks, or Karakeep's search
  for what you type; a result opens in a new tab.
- Recent rows offer Copy and Share for a past page, using the exact
  address recorded for it. Android 13+ confirms the copy itself; older
  versions show "Link copied".
- Settings › Karakeep › List for saves: saved pages are also added to a
  manual Karakeep list you choose.
- Recent, Hister and Karakeep results mark the words you typed, ignoring
  case and accents.
- A launch screen with the Combray icon, shown until your open tabs are
  restored (at most two seconds).
- More › Close tab closes the current tab, with the same Undo as Recent.
- The address editor lists up to five open tabs and recent pages that match
  what you type: a tab switches to that tab, and a
  page opens where the typed address would. The matches come from this
  device; nothing is sent while you type.
- While Combray is dark, light pages without a dark design of their own
  get dark colors, like Safari's Adaptive Dark Mode. Pictures, videos and
  pages that declare their own color scheme keep their colors. Turn it
  off with Settings › Display › Darken light pages.

### Changed

- Site checks skip dedicated sign-in and account subdomains even when the
  path and query contain no sensitive words.

- `scripts/install.sh` and `scripts/build.sh --install` name the attached
  devices when more than one is ready, and refuse an `ANDROID_SERIAL` that is
  not one of them, instead of leaving Gradle to fail with "More than one
  device/emulator" after the build. `ANDROID_SERIAL` chooses the device
  Gradle installs to.
- The Undo snackbar after closing a tab names the page when it has a usable
  title, bounded to one line; untitled tabs keep the short message.
- The dark scheme's lowest container sits above the charcoal surface instead
  of below it, and the launch window shows the emblem on the launcher
  artwork's pine tile, so the splash reads as the icon in light and dark.
- Typing in a page field no longer makes the browser re-read its tab state
  from the database on every keystroke; only the caret is updated.
- Hister is now labeled Nogon in Combray and sitecheck. Existing server
  addresses, access tokens and queued captures carry over.

- `scripts/build.sh` now builds the debug APK by default and `--install`
  installs it without extra flags; pass `--release` for the signed release
  variant (the `COMBRAY_KEYSTORE_*` / `COMBRAY_KEY_*` variables still apply
  there only). `--debug` remains accepted.
- Tapping the address no longer opens a sheet: the bar itself becomes the
  field, rides up with the keyboard in one motion and dims the page, which
  keeps its layout meanwhile. ← (or Back, or a tap on the page) leaves, ✕
  clears the text, and + opens a new tab. Above the field, one list grows
  upward: what Go will do, tinted, the other reading of the text, then up
  to five matching tabs and recent pages, the best nearest your thumb.
  Typing no longer makes the list blank and come back with every key, and
  the page's own address offers no Go button until you change it. Home's
  search field uses the same list.
- Browser preferences (appearance, tab count, closing unused tabs, Home
  sections and text size) commit to disk off the main thread before the
  choice is published. A failed write shows a generic failure and leaves
  the previous choice; text size's immediate preview rolls back, and rapid
  steps keep their order.
- Refresh the verified Gradle and Java setup actions, AGP, KSP and Android
  Guava pins together so CI tests the combined build dependency set.
- Play stays within reach on pages whose own video player shows an error:
  the offer to open the page's audio or video in the player now stays
  until you play or close it, the address field shows Play while the page
  has media, and tapping the page's player brings the offer back.
- The engine sleeps until a message or pending deadline instead of polling
  every 250 ms. Capture, dialog, reload-pull, media and paint retries stay timed.
- The media notice offers Play.
- Release builds are shrunk and optimized with R8, which makes the app's
  own Kotlin and Compose code faster and cuts its compiled code from about
  34 MB to 5 MB. The engine bridge ships the rules that keep its JNI names.
- The media notice waits until the page has loaded when none of the
  page's audio or video has a web address, and a page that moves to
  another address (a single-page app's route change) and loads media
  there gives a new notice.
- Pages can measure SVG shapes: the engine implements `getTotalLength()`
  and `getPointAtLength()`, which stroke drawing and motion-path
  animations call.
- Pages built from deeply nested flex containers no longer freeze while
  laying out: the engine takes upstream's flex layout reuse.
- Update the engine to the latest downstream `combray/0.7` commit: patched
  zstd crates, `console.table` and `console.dirxml`, inline SVG attribute
  names that scripts can read again, and `performance.measure()` from
  `fetchStart` and other navigation timing names.
- Pages can use FontFace and `document.fonts`, `adoptedStyleSheets` and
  IndexedDB: Servo's experimental support for them is now on.
- Move the engine to Servo v0.7.0 (downstream `combray/0.7`). It brings
  upstream's fixes for script hangs while scrolling, patched TLS and crypto
  crates, and a backported fix for a crash when a pending `setTimeout`
  callback was collected before it ran. Hidden tabs are throttled by Servo
  itself now, and only the selected tab has system focus.
- The new-tab page maps only the frequent-site tiles it still has room for,
  so a long history no longer builds thousands of discarded tiles on every
  ranking update.
- Every verified APK (release, Engine and CI artifacts, `scripts/build.sh`)
  must carry the third-party notices. The device checks' test APK is no
  longer a downloadable CI artifact.
- Native checks keep host memory, process and cgroup samples and host and
  guest kernel logs to investigate intermittent ADB loss. Tests, VM
  resources, renderer and timeouts stay unchanged; no cause is claimed.
  Launch supervision records the owned emulator child's exit or signal
  and reaps it. Old pid files are evidence, never permission to stop a process.
  Bounded crash classification runs on the test runner and exports only known
  SDK module names and exception codes, never raw dumps or private payloads.
  The device job uses a pinned Ubuntu 24.04 LTS host for a bounded environment
  trial after host-emulator SIGSEGVs, not a claimed root-cause fix.
- Build Servo from an exact commit in `L-K-M/servo`, preserving upstream
  history and keeping all changes and review downstream. Retire the local
  patch stack; treat the source checkout as disposable build input. Add native
  host, Android ABI and emulator fixture validation for engine-related PRs.
- Paint heartbeats and other engine events that cannot change anything
  stop running three database reads on the command queue, and the open
  tab count is a COUNT query instead of loading every open row; taps
  and page events share that queue, so it stays short.
- The active tab is one joined query instead of a session read plus a tab
  read, and releasing hidden renderers reads the open tabs once instead of
  once per live view.
- A complete pine and ivory palette in light and dark mode: sheets,
  dialogs, menus, snackbars and the tab count no longer show Material's
  default purple or red, and the bottom bar's color reaches the screen
  edge under the navigation bar.
- Recent no longer restarts three database observers on every keystroke
  of its filter: it reads the newest rows while you browse and up to
  5,000 retained visits once you type, and filters in memory.
- Hister capture no longer has a pause/resume row in More; the capture switch
  stays in Settings.
- Save shows a bookmark instead of a star, which in Karakeep means
  Favourite: an outline, filled while saving, with a check once saved.
  Recent shows stacked pages instead of a list.
- Touch feedback, if enabled on the phone: a long-press on a page, a save
  Karakeep acknowledged, and a save that needs attention.
- Move the engine to Servo v0.8.0 (downstream `combray/0.8`), with every
  downstream engine change carried over. It also takes patched `url`,
  `cookie` and zlib crates and adds `Element.checkVisibility()`, which
  some pages call to filter the elements they show.
- Recent opens on Open tabs. All, Hister and Karakeep are chips beside it;
  Hister search moved there from the "Search all history" button.
- A closed tab's page keeps its place in Recent, ordered by when the tab
  was last used rather than moved to the top.
- Back on a page another app's link opened returns to that app; the page
  stays in history only, unless you switched tabs meanwhile.
- Back on a tab a page opened, or that you opened with the link menu's
  Open in new tab, closes it and returns to the tab you came from instead
  of leaving the app. The page stays in history.
- `scripts/build.sh` builds the engine first: it installs the pinned NDK
  and Rust toolchain when missing and fetches, verifies and patches Servo
  whenever the tree is missing or was prepared with other patches. Builds
  default to arm64; set `COMBRAY_ABI=x86_64` for the emulator. The build
  and check scripts also select the NDK's macOS tools and fall back to
  `shasum` (not yet verified on macOS).
- Gradle 9.8.2, Kotlin 2.4.21 and Room 2.8.5.
- CI also compiles the device checks, fails when Room's exported schemas
  are not committed or a committed version's schema changed, and checks
  the engine bridge's Rust formatting and page-script syntax.
- On a Kagi results page, the address sheet starts with your search words
  instead of the results address.
- The address sheet no longer shows an error before you type, and its
  buttons stay on one line, shortened in the middle, with an icon for
  search or address.
- Recent rows show the site's initial and, for open tabs too, when you
  last used them, so two tabs on one page can be told apart. Only the
  current tab is highlighted. Day headers name the weekday for the past
  week. TalkBack announces the scope chips as tabs and says what tapping
  a row does.
- Recent's scope chips wrap onto a second line at a narrow width or a
  large font, so Hister and Karakeep stay visible instead of scrolling
  off-screen. The local filter's keyboard Search key puts the keyboard
  away; the filter still applies as you type.
- The Hister field's hint reads "Words you remember, searched in Hister…".
- Reader view sets the article in a serif reading face (the system's Noto
  Serif) with a larger title, and has a "Show the page" button at the top.
- The build has no Kotlin compiler warnings left, so a new one stands out.
  One unit test waits for the capture fallback timer instead of sleeping
  for as long as it should take, and a new one removes Karakeep while its
  save is on the wire.

### Changed

- Move the engine to Servo v0.9.0 (downstream `combray/0.9`), with every
  downstream engine change carried over or replaced by upstream's own.
  Text is shaped by HarfRust, as in upstream's builds of this release.
- Engine events name the schema they are written for, and a native/Kotlin
  schema mismatch fails loudly instead of misparsing events one by one.

### Fixed

- Settings service tests wait for the saved confirmation to reach the UI instead of
  racing its delayed composition after a successful save.
- Site checks exclude hidden `noscript` fallback markup when comparing
  text on pages with form controls.

- A page with an embedded frame whose address answers "no content"
  finishes loading instead of waiting for that frame forever.
- The engine's `curve25519-dalek` dependency is updated for
  RUSTSEC-2026-0620.
- Pages whose scripts add methods to `HTMLDocument.prototype` and call
  them on `document` no longer stop with a script error.
- The engine's `serde_json` dependency is updated for RUSTSEC-2026-0649
  and RUSTSEC-2026-0650.
- A page that deletes one of its IndexedDB databases while it still has
  the database open no longer crashes when it uses the database again;
  the delete waits until the page has closed it.
- The engine's `p521` and `ecdsa` dependencies are updated for
  RUSTSEC-2026-0662.
- Pages whose scripts ask `document.fonts.check()` whether a font is
  ready no longer stop with a script error.
- Pages whose scripts read the view box of an SVG drawing
  (`svg.viewBox`) no longer stop with a script error.
- A page no longer looks like it is loading forever after Reader view, or
  after its own scripts build another document: the progress line stops,
  the Reader toggle comes back in place of Stop, and pull-to-reload works.
- An outbox handler that cancels itself now fails its job instead of being
  retried to the attempt limit.
- The address editor rejects ports outside 1–65535 before navigation,
  including scheme-less home addresses and bracketed IPv6, instead of
  offering an address that cannot be opened.
- Failed Nogon and Karakeep searches offer Retry without changing the query;
  rejected credentials and unreadable answers offer Settings directly.
- A killed credential write no longer leaves an orphan temporary file behind,
  and two concurrent writes to one credential cannot interleave their bytes
  into an unreadable ciphertext.
- A tap on one document can no longer authorize a replacement document to
  hand a `mailto:`, `tel:` or other external link to another app.
- A report's trimmed address no longer keeps a bare trailing slash, so the
  preview and the restored address agree.
- Simple dark logos and icons stay visible when light pages are darkened;
  photos, animations and scanner-like codes keep their pixels.
- An unexpected Nogon or Karakeep read failure now stops the search progress
  indicator and allows the next query to recover, without exposing exception
  details.
- Pages that support both color schemes get dark default colors in Dark,
  and new tabs stay dark while waiting for their first page to paint.
- FUTO Keyboard can show each letter in a new rich-text comment editor
  before Space commits the word. The keyboard receives the real initial
  caret instead of an unknown position.

- Page info scrolls, so a long address can be read to its end at large
  font sizes, and the connection details below it stay reachable.
- Pages that lay out their main column with CSS subgrid
  (`grid-template-columns: subgrid`) fit the screen again: the column
  now follows the parent grid's columns and line names instead of
  growing to its content, so an article no longer renders 1260px wide
  in a 412px viewport with most of the text off screen. Nested
  subgrids and dynamic style changes follow too; gaps inherited from
  the parent grid and some baseline cases are not covered yet.
- A page whose ad scripts close the document from inside
  `document.write()` content no longer kills the tab after a while
  ("This page stopped working."): the written content is kept and the
  page keeps running.
- A PDF page that failed to draw at the current size can recover: a resize
  draws it again, and tapping its error note asks for the page again. A
  problem that clears the viewer releases its page canvases before the
  elements leave the page, rather than waiting for garbage collection.
- Integration fixtures reserve unreachable loopback ports until test cleanup,
  so another listener cannot turn an offline test into a real HTTP request.
  Their connect waits are bounded separately from response reads.
- Reader view's article title is bold: it printed regular, lighter than the
  article's own section headings, because the system serif has no medium
  weight.
- Malformed engine events and failed shared-link/file operations log exception
  classes, not diagnostic values that can quote private input.
- Settings no longer decodes whole job payloads (up to 256 KiB of
  captured page text) per row while composing the queue. Jobs record
  their address at enqueue in a `url` column (schema 6, auto-migrated).
  If no address can be recovered, a row shows "Unknown page", never its
  raw dedupe key or report id. Legacy payloads are decoded off the UI
  thread; flow updates may repeat that work. Finished captures and reports
  drop the address with their payload; failed and waiting rows keep it
  for their retry.
- Recent and Home's Continue card say "Just now" for a page used within
  the last minute, instead of "0 min. ago". A long site name in a Recent
  row now gives way, losing its start, instead of pushing the time off the
  row: the time is what tells two tabs on one page apart.
- The site-report service refuses JSON nested deeper than 32 levels on
  every Python. It used to rely on Python's recursion limit, which
  Python 3.15 no longer reaches, so CI on the new runner image failed.
- The report service drops old hourly rate-limit windows without scanning
  them on every report. It also syncs a new database's directory entry
  where supported, reducing the risk of losing that entry after power loss.
- Home's dock shows Recent in the same style and colour as Nogon, Karakeep
  and Menu beside it. The Continue label no longer has a rule under it that
  Quick links lacks, and Edit and Add link line up with the labels.
- The messages shown when the engine is missing, failed or starting, and the
  page-crashed message with its Reload button, can no longer run off a small
  screen at large font sizes: they scroll instead. Address sheets identify
  their pane, and status messages expose polite accessibility updates.
- Karakeep's connection check verifies a bookmarks-list response before
  reporting a working connection. A proxy login page or unrelated HTTP 200
  response now reports the wrong address instead of a false success.
- Check connection in Settings no longer tells you to check the address
  when Karakeep, Hister or the report service is failing or busy. A
  request timeout (HTTP 408), rate limit (429) or server error (5xx) now
  says the server answered with an error and to try again later, matching
  the statuses queued saves, captures and reports retry.
- A search typed into the new-tab page's field survives switching to a page
  tab and back. Before, the draft was dropped with the field and you typed
  it again. Starting a new entry clears the earlier draft and shared prefill
  instead of restoring them into a different tab or entry.
- Sites whose firewall refused Combray with only "Access denied" open again.
  Such firewalls take a browser that calls itself Firefox without the
  `Gecko/` token Firefox sends for a forged one, and Servo's user agent had
  none. Combray now sends Firefox for Android's token in front of Servo's:
  `Mozilla/5.0 (Android 10; Mobile; rv:153.0) Gecko/153.0 Servo/0.7.0 Firefox/153.0`.
- You can type into rich text editors, such as the comment and message
  boxes that pages build from editable elements rather than form fields.
  Tapping one opens the keyboard, and typed text, Backspace, Enter and the
  left and right arrow keys reach it. Before, no keyboard opened, the
  keyboard's text went to form fields only, editors such as Lexical
  rejected the engine's input events, and Backspace deleted nothing in
  them; text typed after Backspace in other editors came out huge.
- Reloading a page sends the referrer of the request that first loaded it,
  as Firefox does, instead of the page's own address. A bot check that
  compared the two requests turned the reload away.
- Pages behind a bot check that measures SVG shapes no longer block
  Combray as automated: Servo now answers SVG's `getBBox()`,
  `isPointInFill()` and `createSVGPoint()` (with `createSVGMatrix()` and
  `createSVGRect()`), as other browsers do, so the check can finish.
  Chart libraries that lay out labels with `getBBox()` work on shapes too;
  boxes of SVG text are not computed yet.
- Pages whose scripts check for SVG's `SVGAnimatedString`, as some site
  generators' link prefetching does, no longer stop with a script error:
  Servo now has the interface, and `className` on SVG elements reflects
  `class` through it, as in other browsers.
- The engine's zlib binding (libz-sys) is updated to 1.1.31, which clears
  a dependency advisory against its build script.
- Find in page puts the cursor in its field once the bar is placed, and again
  when the keyboard hides, without pulling focus back from Previous, Next,
  New tab or Close as the bar moves.
- Pages wider than the screen can be seen whole: a pinch zooms out until the
  page's full width fits, and a page that sets no initial zoom, such as an
  older page with a fixed-width table, opens zoomed out that way, as in other
  mobile browsers. Pinch zoom stopped at 100% before, so only the left part
  of such pages showed. Zoom no longer carries over to the next page.
- Pages no longer fail with "client error (SendRequest)" when Combray sends
  a request on a connection that the site or the network has already
  closed, as after the phone sleeps or switches between Wi-Fi and mobile
  data: Servo sends the request again on a new connection, as other
  browsers do. A form submission is not sent twice.
- Inline SVG icons without a `viewBox` no longer widen pages: Servo clips
  inline SVG roots, as other browsers do.
- Text with a large negative `letter-spacing` no longer reports a negative
  width to page scripts.
- Pages served over HTTP/2 with large response headers (long security
  policies, for example) load instead of showing a network error. Servo
  now accepts header lists up to 256 KiB, as Chromium does, instead of
  hyper's 16 KiB.
- Pages no longer grow wider than the screen and scroll sideways when a row
  of an icon or a short word beside a long text sits in an auto-sized grid
  column, table cell or float. Servo now sizes such rows as other browsers do.
- Wrapped rows of short labels with gaps between them, such as an article's
  byline, no longer break each label onto two lines while the row has room.
- Animations given as one object per property (`{opacity: [0, 1],
  offset: [0, 0.4]}`) start instead of failing with "Keyframe offsets
  must be numbers.": Combray spreads the offset, easing and composite
  lists over the keyframes as the Web Animations spec does.
- Pages that close a message port right after transferring it load and
  scroll again. Servo's script thread crashed on that call, leaving the
  page frozen on screen.
- When a page's script engine crashes, Combray shows "This page stopped
  working" with Reload instead of a page that no longer scrolls or
  responds: Servo now hears of the crash.
- Cloudflare security verification no longer stalls until it reports error
  `300031`. Servo now delivers worker and port messages with an empty
  origin, as browsers do.
- Console logging no longer runs page code, and Servo's WebDriver helpers
  appear only under WebDriver. Pages could use either to tell Combray from
  an ordinary browser.
- A refused link in Reader keeps the article open instead of discarding it.
- Keep pull-to-reload working through coalesced touch moves without
  overriding a page's refusal.
- Honor matching CSP nonce properties on inline styles and scripts in Servo.
  Live verification remains under investigation.
- Selecting or swiping tabs no longer reorders them. Open tabs keep creation
  order across pauses and restarts; history stays recent-first.
- Show the keyboard for fields inside shadow roots, and offer Paste when
  you long-press an editable page field.
- Pages retain their scroll position when embedded frames load or close,
  preventing brief flashes of an earlier position while scrolling.
- Horizontal swipes across the URL bar or buttons switch tabs only after
  release. Cancelled, vertical and two-finger gestures keep the current tab.
- The notice that a page's audio or video opens in a separate player no
  longer goes missing when the media starts loading before the page
  reports itself: in a new tab, or after another page of the same site
  that already showed its notice. Media found while a page you asked for
  never arrives (a download, a 204 answer) is offered on the page you are
  still on.
- Queue UI tests dispose Compose before closing Room, so live collectors
  no longer query a closed database during fixture cleanup.
- Service-form tests run tightly ordered callbacks in one UI turn, so test
  synchronization cannot start a save before the edit they mean to exercise.
- Service-form tests keep main-thread continuations running while waiting
  for fixture admission, instead of blocking their own pending Room replies.
- Preference feedback tests dispose Compose before closing their fixture scope
  and Room, and release a failed test's scripted commit latch before the
  bounded cancel-and-join, so cleanup cannot hang on an admitted write.
- Device-check runs log each request the fixture server receives, and
  their summary lists every failed report-only check and every check
  slower than 30 s.
- A tab selected while Combray is in the background, for example when a
  page closes its own window, stays hidden and unfocused, so it stays
  throttled until you return to the app.
- Charts and other inline SVG styled from their page now render in their
  real colors and text: the engine resolves the page's class rules,
  custom properties and `var()` references when it rasterizes SVG.
- `scripts/install.sh` and `scripts/build.sh --install` check for a usable
  device before building and say why there is none (USB debugging off, the
  phone's prompt not accepted, an offline connection, or a second adb
  version), instead of Gradle's "No connected devices!" after the build.
  The app launch after installing now finds the SDK's adb through
  `local.properties`.
- Scroll-to-top/bottom buttons fade out after scrolling stops and return
  on the next scroll, on pages and in Reader view.
- A failed history commit no longer lets a capture label the new page's
  text with the old address. Capture requests and replies check the
  persisted visit and document identity, including same-address reloads.
- A PDF, or another file Servo cannot show, no longer reaches Hister as
  the sentence "Unknown content type (application/pdf).", and reader view
  no longer offers that sentence as an article. Servo shows such a file as
  a one-line page of its own at the file's address; capture and reader
  view now read nothing from it.
- The notices show the whole LLVM license for libc++ instead of its
  heading, twelve crates' real copyright notices instead of SPDX
  templates, and aws-lc-rs's own notice next to the generic ISC text.
- Pages without a dark color scheme keep readable dark text on white when
  Combray is dark; site CSS and metadata can still opt into dark colors.
- New tab focuses Home's existing search field. Typing, local suggestions
  and shared search text stay in the page instead of opening another sheet.
- The address editor has an explicit Close button. On Home it ends typing
  without closing the tab or discarding the draft.
- Notices such as "Tab closed" follow the app's light or dark appearance.
  Home also covers the white native surface behind the notice.
- Closing the active tab returns to the next open page in Recent, skipping
  unused Home tabs while another page remains open.
- Servo source preparation announces the large checkout and shows Git progress.
  Rerunning a build replaces partial or edited source and removes untracked
  leftovers, reusing downloaded objects and ignored build caches.
- Kimi's blog startup no longer rejects `:has()` in DOM selectors. Stylesheet
  `:has()` remains unsupported while Servo's style invalidation is incomplete.
- Pass swipes over empty fixed-position scroll boxes to the page. Preserve
  script scrolling and pages that deliberately lock their viewport. Live
  Reddit loading remains unverified: Reddit blocks the test host.
- A `Retry-After` header too large to convert to milliseconds now waits
  the six-hour ceiling. The conversion overflowed, so the server's delay
  was replaced by the ordinary backoff or an arbitrary one. A value beyond
  64-bit range is still ignored.
- Tapping Save with Karakeep not set up now says so even when the address
  looks like it carries a login token, instead of claiming the address was
  withheld for safety.
- Credential-bearing parameter names are matched after a single percent-decode,
  so an encoded `token`/`access_token`/`auth` name in a query or fragment is
  still sensitive and is never sent to Karakeep or captured for Hister.
  Double-encoded names and ordinary parameters are unchanged, and escapes the
  decoder rejects remain conservative (sensitive).
- The Recent tab-count badge caps its visible label at "99+" so large
  counts fit the badge; TalkBack still hears the exact number.
- When the app goes to the background, Combray now also asks the engine to
  slow the page on screen, not only hidden tabs, until you return. Servo
  0.6.0 does not honor this reliably yet: it ignores the request for a page
  that has not loaded yet and lifts it whenever a new page loads.
- An engine that fails before it is ready (for example a graphics driver
  error) now shows the engine-failed message instead of claiming the
  engine is still starting forever.
- Recent's Hister and Karakeep scopes no longer send the local filter
  to the server on their own: the panels prefill the field, and the first
  request needs a keystroke or the keyboard's Search key inside the
  panel. A blank Karakeep field still lists the newest bookmarks, and an
  unchanged query is resent by an explicit submit.
- The Hister and Karakeep scopes keep the last results on screen while a
  new search is in flight, show a progress line, and a failed page keeps
  its rows and cursor for a retry. Karakeep's Load more waits for the
  current page, so repeated taps no longer start duplicate requests or let
  an older page append rows or release a newer request's gate.
- A Hister search whose answer names one address twice, as when its
  index and its history both match, no longer crashes Recent's Hister
  list with duplicate row keys. Rows are deduplicated by the exact
  address, preserving promoted-history order.
- Hister search no longer shows a "More results" button that does nothing
  after the last page, or under "No results in Hister." While more results
  load, the button waits under a progress bar; if they fail, the reason
  shows above the results.
- A service attempt now sends at most one request. A handler that sent
  twice could have re-sent a request that may already have reached the
  server after failover to the alternate address; the attempt fails loudly
  instead, and the queue does not retry the violation.
- Settings service forms admit one configuration action at a time. A second
  tap while a save or check runs is ignored, and a delayed result no longer
  clears or describes a newer edit: the address and key tapped are the ones
  saved, and the draft stays.
- Save settings and Check connection in Settings wrap to two lines
  instead of running off the screen when large font settings make them
  too wide for one row.
- Changing Karakeep's server address cancelled every unsent save without
  a word. Those saves now wait in Settings, which offers to send them to
  the current address or discard them.
- In Recent, the current tab stays above the pages you browsed in it and
  under the right day. A page you navigate away from is kept for seven days
  from when you left it, not from when it loaded.
- Recent's Open tabs said there were no recent pages, or that nothing
  matched, while All had some. It now says there is no open tab and
  offers to show all recent pages.
- Relative times and Today/Yesterday in Recent went stale while the sheet
  stayed open; they now update every 30 seconds.
- After scrolling Recent, a new filter or scope could leave its first
  matches out of view; the list now starts at the top.
- The Recent list reserves the height of its Undo snackbar, so the last
  row can scroll clear of it instead of sitting under the action.
- Starting the app with open tabs no longer shows "New tab" for a moment
  before the restored page, as if the tabs were lost.
- A save or capture made while its server cannot be reached no longer stops
  after ten tries: attempts that could not connect sent nothing and do not
  count. Save shows "Waiting for Karakeep" instead of a spinning "Saving",
  and asks for attention once its server has not answered for a week.
- Hister capture admission is transactional: a replacement capture is
  charged only for the room it takes, and a capture paused after claim is
  held without spending an attempt. Unchanged text is sent again after a
  failed or discarded capture, but not after Hister accepted it or refused
  it on purpose (406/422).
- A page Hister refuses on purpose (its skip rules, or sensitive content) is
  dropped with its text instead of staying as a stopped capture that counts
  against the capture budget.
- Two services configured for the first time at the same time could race the
  device's first Keystore key creation, and one could replace the key the
  other's credential had just been sealed with, silently losing it. Key
  creation is now serialized process-wide across store instances. The device
  check uses its own Keystore alias and directory, so it never deletes or
  overwrites the app's real credential.
- Addresses with common credential parameters (`auth_token`, `accessToken`,
  `X-Amz-Signature`, `sig`, `key`, `oauth_token`, `client_secret`, an OAuth
  `code` with its `state`, session IDs) could be saved to Karakeep or captured
  to Hister. Parameter names are now compared without case or separators,
  path matrix parameters (`;jsessionid=`) count too, and pagination cursors
  such as `pageToken` and `NextToken` are still allowed. In a fragment only
  `name=value` pairs count, so an anchor such as `#token-usage` is not
  mistaken for a credential.
- Scrolling a long article in reader view does less work: each block's text
  is built once, not again every time the screen around it recomposes.
- Reader view showed numbered lists as bullets, and section headings
  smaller than the text under them. Numbered items now show the page's
  numbers, and no heading is smaller than the body text.
- A typed address, a reload, or a new or restored tab showed no loading line
  until the server answered, so a slow server looked like a tap that did
  nothing. The line now shows from the request.
- Pages with `<video>` or `<audio>` downloaded every media file in full,
  although Combray cannot play audio or video (its Servo build has no media
  backend), and by Servo's source never finished loading. Combray now
  cancels these loads before they start, so the page's error handling and
  fallback run, and says once per page that its audio or video can't play.
- Pages could open new tabs by themselves, on load or from a timer, and
  each new tab could open the next. A page now opens a window only right
  after your tap, one per tap; Combray says when it blocked one.
- Tapping a `mailto:`, `tel:`, map or app link on a page replaced the page
  with an error. Combray now asks whether to open such a link in another
  app; Open hands it to the app that handles it, or says that none can,
  and an `intent:` link's fallback page opens instead. A link that opens a
  new window for another app no longer leaves a blank tab or a "Tab
  closed" notice, and a malformed `intent:` link is refused instead of
  closing Combray.
  Pages can no longer open apps without a tap (the end of a scroll does
  not count), nor `file:` addresses at all, and `intent:` links may not aim
  another app at device data (`file:`, `content:`). The page stays on screen, but
  Servo still stops what it was loading: a link tapped before the page
  finished loading leaves it unfinished.
- A share or "Search with Kagi" selection of any size is handled without
  copying and scanning all of it on the main thread, which could jank or
  freeze the app for a multi-megabyte share. A link is now found up to the
  first mebibyte of the share, past the old 64 KiB scan point; a link that
  runs past the limit is refused rather than cut.
- After an HTTP sign-in, the page's address carried the username and
  password (Servo 0.6.0 puts them in the URL), so the address bar,
  Recent, Share and restore after a restart showed or kept them. The
  engine and the app now leave them out of every address; opening the
  page again from Recent or after a restart asks you to sign in again.
  Like other signed-in pages, such pages can now be saved to Karakeep
  and captured for Hister.
- Proxy sign-ins Servo saved in its profile are deleted when the engine
  starts instead of being sent again after a restart. They still reach
  the disk while the app runs until a Servo patch change.
- Large Hister requests retain the longest text prefix that fits the JSON
  byte limit, without splitting Unicode characters or over-trimming escaped
  text. Multibyte titles and Karakeep search queries stay bounded too.
- With Hister capture on, a large page could stop responding for seconds
  after it loaded while Combray read its text. Reading now stops in time
  and keeps what it has, and waits while you scroll or tap.
- The page keyboard: a field a page focuses on load (as search pages do) no
  longer covers the page with the keyboard before you touch it; tapping the
  field opens it. A keyboard you closed with Back reopens when you tap the
  field again. The keyboard now closes when a form sent with Enter loads its
  results, when you switch tabs or go home, and when the tab closes, and a
  background tab's field can no longer take it.
- Sites built on Next.js, such as anthropic.com, replaced their page with
  "This page couldn't load": Servo 0.6.0 leaves IntersectionObserver off by
  default, and their start-up code needs it. Combray now enables it.
- docs.mistral.ai showed "Application error: a client-side exception has
  occurred": Servo 0.6.0 has no `Element.animate()`, which its marquee
  calls. Pages now get the web-animations-js polyfill (Apache-2.0,
  vendored), installed on the first use of `animate()`, `getAnimations()`
  or `document.getAnimations()` so other pages are unaffected. If the
  polyfill cannot install, every later call reports that cause instead of
  "not a function".
- Reader view drops an article whose renderer has crashed or been
  replaced. The late callback no longer covers the page now on screen.
- Forgetting a site also removes the page an open tab is showing from
  Recent. The tab keeps that address and title, and the page does not
  come back after you navigate away or close the tab, nor when it loads
  again in that tab: after a restart, when Android reclaimed its memory,
  after a crash or on reload. It is not sent to Hister again either.
  The next page the tab shows is recorded as usual.
- A page whose tab is between renderers (evicted, restored, or sent back
  home by a refused address) no longer disappears from Recent when the
  tab moves on: it stays as ordinary history.
- A screenshot encoder Error no longer leaves a site report preparing
  forever. The draft continues without a screenshot; cancellation still
  stops preparation rather than being reported as a copy failure.
- Tapping Send again retries one failed report using its original payload
  and destination, rather than claiming a still-failed job is queued.
  Parked reports and unconfirmed retries say the earlier report was saved
  and offer Settings, without claiming new delivery or overwriting it.
- The browser starts once and keeps working after an internal error. A
  second or concurrent start no longer starts a second work queue, and an
  `Error` in one state update (for example running out of memory while
  preparing an article) no longer silently stops every later navigation,
  tab and history action until the app is restarted. Cancellation still
  stops the queue.
- A crashed renderer's pending capture, article, find and keyboard work is
  dropped, and only its own: a stale crash from a replaced view no longer
  clears a healthy tab's requests, and a ready Reader snapshot survives its
  renderer's crash.
- The durable queue: one broken job cycle (a storage error, a recorder
  bug) no longer strands the jobs behind it or skips their wakeup; a job
  whose worker died before finishing stops at the attempt limit instead
  of being reclaimed forever; re-saving a failed page sends its current
  title; a resumed job restarts its attempt budget; a claim that keeps
  failing waits a minute between tries instead of retrying at once.
- The address chip no longer draws a lock or says the connection is
  encrypted just because the URL starts with `https`. Cleartext HTTP is
  still called not encrypted. Page info no longer claims a verified
  connection the engine has not reported.
- System Back and the bottom bar's Back now answer an open page question
  (a script dialog, a `<select>`, sign-in, or the leave-page prompt, where
  Back answers Stay) instead of navigating the page behind it.
- Files picked for a page's upload survive a delayed startup cleanup: the
  one-time cleanup finishes before the first pick is copied and removes
  only copies from earlier processes. A provider's failure message, which
  can name a private attachment, no longer reaches logcat.
- The bottom Back button now does what system Back does: it leaves
  Reader view first, and on the first page of a link another app opened
  it closes that tab and returns to that app.
- A Hister search answer that is JSON but not a search result (neither a
  `documents` nor a `history` field, or either of the wrong type) is
  reported as malformed instead of an empty search. A null list, which
  Hister sends for an empty one, still counts as empty.
- On a screen narrower than 516dp the address sits on its own row above
  the actions, so the site name stays readable. Wider screens keep the
  single row, and snackbars stay clear of the bar either way.
- Pages read a real screen and window size: `screen.width`,
  `screen.availWidth` and `outerWidth` (and their heights) were 0, which
  broke sites that size images or layouts from them. The screen is the
  page area.
- `scripts/m0/fetch-servo.sh` applied none of Combray's Servo patches in a
  clone of this repository: `git apply` skipped their files and still
  succeeded, so the engine failed to compile (`no PipelineId in the root`).
  Each patch is now checked to have landed.
- Settings' "Capture is paused" notice for the 20 MB budget cleared only
  when another page was captured. It now follows the queue: it shows
  while the waiting text leaves no room for a full-size capture, or for
  the largest one refused so far, and clears once sent, expired or
  discarded captures make room.
- Abandoned Hister captures expire after seven days, including when a
  running queue crosses the age limit. Expiry clears page bodies and
  rejects late results without invalidating a live request's lease.
- The Paste/Cancel menu of a page's text field opens above the keyboard
  at the bottom of the screen instead of at its top-left corner.
- A page's prompt dialog labels its text field, so TalkBack names it.
- A device check whose fixture server could not start (another run holds
  the port) now stops and says so instead of testing against no page and
  reporting timeouts.
- `scripts/check-app.sh` skipped the reader view checks: its default run
  now covers every device-check class, and `--list` prints them.
- Forgetting a page or site cancels its scheduled capture, including other
  fragments of the same page and timers already queued for execution.
- Hister capture keeps spaces between inline pieces of a sentence, so
  adjacent links no longer turn into a single search word.
- Forgetting a page or site commits local deletion and queued Hister
  cancellation together, so a crash cannot leave forgotten text queued.
- Volume, media, headset, camera and call keys work again after you touch
  the page: the page kept every key, including the ones it cannot use.
- A reload that fails, such as offline or when a tab is restored, no longer
  hides the page from Recent or renames it "Error loading page", and a
  reload no longer blanks the page's title while the new one loads.
- Searching Recent looks beyond the newest 500 visits, up to 5,000 retained
  ones.
- Undo after closing a tab other than the current one reopens it in the
  background instead of switching to it.
- More and Settings open fully expanded instead of at half height, which
  hid their last rows; More scrolls when it is taller than the window.
- Device-check summaries no longer pass a run whose app process crashed or
  was killed as not responding after some checks passed: the check in
  progress shows as crashed and the unreached ones as not run.
- Reader view leaves a page whose address changes, including single-page
  and hash-routed navigation, and drops its delayed article result.
- Local APK names now use the packaged architecture instead of always saying
  arm64. Staging rejects missing native libraries, wrong ELF architectures and
  stale APKs that do not match Gradle output metadata. Failed copying or
  hashing preserves the previous APK and checksum. Release CI applies the same
  packaging checks before staging an arm64 artifact.
- A Karakeep save is recorded as soon as its bookmark is acknowledged, so a
  failed list step, a deleted list or an offline retry no longer hides the
  save or creates a second bookmark. The receipt stays bound to its server,
  credential generation and claim: another account at the same address must
  recover its own bookmark id. A failed create is not called a list failure,
  and a corrupt payload no longer rolls back an acknowledged delivery.
  An older saved record no longer masks a new save still pending or waiting
  for a connection.
- A Karakeep save with a chosen list stays pending if its acknowledgment
  has no usable bookmark ID. Duplicate-safe retries recover the ID and
  finish list membership, or stop with a visible failure.
- A `data:` page could make the address chip, Recent and its dialog titles
  name another site by putting `://` and that site's name in its own
  address. Pages without a host now show a fixed label chosen by their
  scheme alone ("data:", "file:", "about:blank"), never text from their
  address, and their dialogs say "This page says".
- A typed home-server address opens over plain HTTP when that is likely:
  `192.168.1.10`, `10.0.0.2:8080`, `localhost` and other private or
  loopback addresses now go to `http://`, with HTTPS one tap away. Names
  such as `keep.lan:3000` or `nas:5000` still try HTTPS first, but offer
  `http://` instead of a Kagi search that would leak the name.
- A typed `user:password@host` without `https://` was sent to Kagi as a
  search, password included. It is now refused like other addresses with
  credentials, also as one word of a longer text, so a search such as
  `ssh://git@host failed` or `com.example:lib:1.0@aar` is refused too. An
  image digest (`nginx:1.25@sha256:…`) is still searched.
- Service setup accepts Unicode (IDN) names without mapping deviation
  characters to a different server. A trailing dot or default port keeps
  existing credential, queue and saved-page bindings. Explicit ports must
  be 1–65535: zero, negative, overflowing, empty or malformed ports are
  refused before a connection, and unsupported addresses report failure.
- An address with `user:pass@` and a host Java's URI parser cannot read
  (an underscore in it, for example) was not treated as sensitive, so it
  could be captured to Hister or saved to Karakeep with its password.
- A page field's keyboard now reports the page as editable only while a
  field has focus, so TalkBack no longer announces the whole page as an
  editable field and the keyboard cannot come back with no field behind
  it. The keyboard's Next action moves focus like Tab instead of
  submitting the field, and a page change retires the old input
  connection, so a delayed word cannot land in the page that replaced it.
- A deletion request longer than the bridge's bounded edit length
  (1,000 characters in either direction), or a negative one, is refused
  instead of clipped: the keyboard is no longer told an edit succeeded
  when only part of it was sent. A cursor position or selection region
  the page cannot represent is refused too, rather than acknowledged
  while ignored. Unmapped keyboard actions (including Previous) no longer
  submit the form as Enter; unsupported replacement ranges and code-point
  deletions do not pretend to edit the page through Android's private buffer.
- A link another app hands to Combray that Combray does not open (one with
  a user name or password in it) now waits in the address field, which says
  why. Combray used to come to the front and show nothing.
- The "Save to Karakeep?" question no longer outlives its screen when the
  phone rotates or the theme changes while it is asked.
- A site whose name begins with "www." and has no further dots, such as
  `www.com`, no longer shows as its bare suffix (`com`) in the address
  bar, tab switcher, Recent and the new-tab page: the label is dropped
  only when a longer name follows it.
- The page no longer flickers when the bottom bar hides or shows as you
  scroll. For one frame, the page appeared stretched and shifted, with a
  white band where the bar had been. The page area now keeps its size
  under the bar, pages lay out above the bar, and a hiding bar leaves
  only once the page under it is drawn.
- Pages whose scripts load from a shared CDN no longer fail module
  scripts after an earlier plain request for the same file: the engine
  no longer reuses a cached response that varies on a header the new
  request sends.
- A long text pasted into Recent's Hister search is cut to 2,000 bytes
  before it is sent, instead of becoming a request the server refuses with
  an error that reads like an outage. Karakeep's search, already cut at
  2,000 characters, now counts bytes too: outside ASCII a character takes
  up to nine in the address.
- A long page title saved to Karakeep, and a Hister search excerpt, are no
  longer cut through the middle of an emoji, which showed as "?".
- Pages whose module scripts use top-level `await` no longer report a
  spurious script error, and errors those modules throw after awaiting
  are reported. SVG polylines and polygons stop measuring at a malformed
  point list, as the SVG grammar requires.
- Setting the phone's date far ahead (or a bad network time) no longer
  deletes browsing history or closes unused tabs. Until the phone
  reboots, retention ignores a clock that runs ahead of the time that
  actually passed; after a reboot the clock is trusted again.
- A PDF that was still downloading when you went back and came forward
  again now opens once it has arrived, instead of showing "The PDF viewer
  stopped".
- Find in page no longer counts, or stops at, text a page keeps invisible
  with `visibility: hidden`, such as the items of a closed menu.
- A long-press no longer opens a link menu on a page that replaced the
  pressed one while the finger was still down.
- A page's file upload no longer copies a file that would fill the phone's
  storage. Combray refuses a pick that would leave less than 512 MB free
  and says so, instead of copying until storage runs out and then
  reporting the file as unreadable.
- Pages that draw SVG charts from data attributes no longer show their
  error state instead of the content: SVG elements now expose `dataset`
  like HTML elements do.
- A page with an enormous title or address can no longer break history
  for good. Android cannot read back a database row above about 2 MB, so
  one such page made Recent, restore and its tab fail until the app's
  data was cleared. A title is now kept to 4,096 characters. An address
  longer than 32,768 characters is not opened and not stored: a page
  that moves itself there still shows, without a Recent entry or an
  address to restore.
- Forget this site also covers a tab that holds a page of the site
  without having loaded it, such as a link opened in the background.
  Loading it later no longer puts the site back in Recent or sends its
  text to Hister, as for a page an open tab already shows.
- Pages that schedule background work with `requestIdleCallback()` no
  longer stop with a script error: the engine now runs idle callbacks.
- A page served with a strict style policy (a Content Security Policy
  `style-src` without `'unsafe-inline'`) that contains a range slider
  no longer freezes its tab, and sliders, meters, progress bars and
  dropdowns render correctly on such pages.
- An image that should shrink to its column (`max-width: 100%`) inside
  a flex row no longer makes the page wider than the screen.
- Pages with embedded frames, such as articles with ads, no longer show
  "This page stopped working" after a while of scrolling. The engine
  crashed when a page read a frame's `location.ancestorOrigins` before
  the frame's content arrived, when a frame whose content a page observed
  for visibility was hidden, and when a nested frame from another site
  loaded while its parent was being replaced.
- Some pages with embedded frames no longer show "This page stopped
  working" as soon as they open. The engine crashed when a page moved a
  style element out of a frame's initial blank page into the content
  that replaced it. Pages that parse HTML without a doctype in the
  background also no longer change how their own class and ID
  selectors match.
- Pages that write into an embedded frame's initial blank page after
  the frame has loaded other content no longer stall that content: its
  pending downloads finish, its live updates stay connected and its
  animations no longer restart.
- SVG labels can be measured by page scripts with
  `getComputedTextLength()` and `getNumberOfChars()`.
- Opening a loaded frame's document keeps requests running when there
  is no navigation to stop. When stopping a navigation does cancel a
  request, its fetch or XHR reports the cancellation to the page.
- A web font declared by two identical style blocks stays registered,
  and `document.fonts.clear()` keeps the fonts that style sheets declare.
- Scripts can read `media` on `<meta>` elements, as theme-color scripts do.
