# Changelog

All notable changes to My News are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

My News is a fork of Capy Reader (GPL-3.0). Changes made in this fork are listed
below; the upstream history is not reproduced here.

## [0.5.60] - 2026-12-25 — the app icon is the owner's v2 artwork

The launcher icon is now the second set from the owner's icon sheet: a newspaper with a globe and a
maple leaf on a `#1192B4` field, with the same glyph as the monochrome layer for Android 13+.

- Adaptive icon: `mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml` keep the colour
  background (`@color/ic_launcher_background`, `#1192B4` in both the day and the night value), take
  the artwork as the foreground (`mipmap-*/ic_launcher_foreground.png`, 108/162/216/324/432 px,
  fitted into the 66 dp safe zone of the 108 dp canvas) and the white glyph as `<monochrome>`
  (`mipmap-*/ic_launcher_monochrome.png`, new) instead of the `mynews_small` drawable.
- Legacy icons regenerated from the same 512 px source: `mipmap-*/ic_launcher.png` (rounded square)
  and `ic_launcher_round.png` (a circle on the background colour) at 48/72/96/144/192 px.
- The night foregrounds in `mipmap-night-*` carry the same artwork, so the icon no longer changes
  with the system night mode.
- Store icons: `app/src/main/ic_launcher-playstore.png` and `fastlane/metadata/android/en-US/images/icon.png`.
- Nothing else moves: package name, signing, the debug build's own background colour, the nightly
  source set and `drawable-nodpi/mynews_small.png` (the notification small icon) stay as they were.

## [0.5.59] - 2026-12-24 — the Google "preferred source" badge goes with the rest of the banners

9to5Mac and its likes carry a plate of their own: two pictures, light and dark, wrapped in a link to
`google.com/preferences/source` and captioned "Add 9to5Mac as a preferred source on Google". Nothing
in its class or id matched the advertising rules, so with the article clean-up on the plate stayed
in the body, alt text and all.

- `AdStrip` takes it out by the exact markers it is made of: an `<a href>` whose host is `google.com`
  (or a subdomain of it, `www.`, protocol-relative `//` and a missing scheme alike) and whose path
  starts with `/preferences/source` is removed, and the emptied wrapper goes with it; and a class or
  id token `google-preferred` or `preferred-source` is advertising under the same rule that catches
  `promo` and `ad-banner`, so a badge block with other markup goes as well.
- The badge is advertising, not one of the groups: it goes whenever Settings -> «Очистка статей» is
  on, whatever the «Поделиться», «Подписки и промо», «Читайте также», «Навигация» or «Короткие
  блоки» switches say. With the master switch off the body is left exactly as it came.
- Nothing else moves: `class="badge"` and `class="some-badge"` stay, a picture of a badge stays, and
  an ordinary link to google.com — a search, a home page, the ads preferences — stays.

## [0.5.58] - 2026-12-24 — the opened article comes in clean, and the subscriptions go in one tap

Two changes land together: the opened article is cleaned before it is shown and translated, and the
subscriptions can be dropped without removing the account.

### Delete all subscriptions in one tap

Starting over used to mean removing the account, and that took the settings and the two keys with
it. There was no way to drop just the subscriptions.

- Settings -> Account: a red **Delete All Subscriptions** button above "Delete Account". It asks
  first: "The feeds and the folders will be deleted; the settings and the account are kept. This
  cannot be undone."
- `Account.removeAllFeeds` unsubscribes from every feed of the account through the same path a
  single unsubscribe takes (`removeFeed`): the delegate drops the subscription on the server, the
  feed row and its articles and article statuses are deleted locally, and the folders left empty
  are cleaned up (`TaggingRecords.deleteAll`). Nothing else is touched: the account stays
  registered, the app preferences, the AI and translation keys and the read history outside the
  deleted feeds remain. Saved pages (`read_later` feeds) are kept.
- The empty feed list drives the onboarding screen of the article list on its own, so the reader
  lands there after going back — no restart.

### The opened article comes in clean

The owner asked for the article he opened to arrive in full, clean and translated — and for
nothing to be fetched or translated behind his back. The clean-up is now one pass in front of the
reader and the translator, and it has its own panel in the settings.

- Settings -> **Article cleanup** (`SettingsPanel.Cleanup`, third item, next to Language and
  Backup; icon `CleaningServices`): the switch "Clean up articles" (on by default), five checkboxes
  of what it may take out — Share buttons, Subscriptions and promo, Read also, Navigation and
  cookie banners, Short blocks — and a note that the clean-up runs for the opened article only.
  The keys are ordinary preferences, so the encrypted backup carries them without a line of code.
- `AdStrip.stripAds(CleanupOptions)`: besides the exact ad markers there are now four groups of
  class/id words (share / subscribe / related / navigation+cookie) and a "short block" rule — a
  `div`/`section`/`aside` with a stub of text and no paragraph, link, picture or heading. Guards:
  headlines and h1-h3 are never touched, everything up to the second paragraph of the article is
  kept, and if the rules together would take more than 30 % of the article's text, none of them is
  applied.
- The same options go into the translation request, so the reader, the coordinator and every
  engine cut the body the same way. The system prompt of the translation now demands that adverts,
  promo, share rows, "read also", subscriptions, menus and cookie banners are dropped and never
  translated: what comes back is the clean text in the target language.
- No mass download and no mass translation: the full text and the translation still belong to the
  opened article alone (`loadFullContent = sticky || translationEnabled`, the background passes
  stay off by default).

## [0.5.57] - 2026-12-24 — the notes rows stop drawing over each other

The settings screen renders every row inside a `Box` (`SettingContent.HighlightableSetting`), so a
row composable that emits two roots gets them stacked on top of each other. The Notes section did
exactly that: `HideShortNotesRow` returned the "Hide notes without text" switch and the "Minimum
note length" dropdown as two siblings, and both were painted in the same spot (the switch of one
on top of the dropdown of the other).

- `NoteFilterSettingsRow.HideShortNotesRow` now wraps both rows in a `Column`; the length dropdown
  is only composed when "Hide notes without text" is on, as before.

## [0.5.56] - 2026-12-24 — the settings and the keys in one encrypted file

Clearing the app data used to take everything with it: the settings and the two keys (the translator
key and the chat model key, kept in the Android Keystore and never backed up). There was no backup
of the settings at all — only the OPML export of the feeds.

- Settings -> **Backup** (`SettingsPanel.Backup`, second item, right under Account):
  - **Export settings** asks for a password twice (at least 8 characters), collects every value of
    the default preferences file and the AI key read decrypted out of `AiKeyStore`, writes them as
    JSON, encrypts with AES-256-GCM (key from PBKDF2-HMAC-SHA256, 200 000 rounds, random 16-byte
    salt, random 12-byte IV) and saves the result through the system file picker as
    `mynews-backup-YYYYMMDD.mnbak`.
  - **Import settings** picks the file, asks for the password, decrypts, shows how many settings and
    which keys the file holds, and after a confirmation writes them back into the preferences and
    into `AiKeyStore`, then recreates the activity. A wrong password, a cut file, a file that is not
    a backup and a file of a newer format each get their own message, no crash.
- The file container: the header `MYNEWSBACKUP1` (format name and version), then the salt, the IV,
  the iteration count and the ciphertext; the header is the additional authenticated data of GCM, so
  a changed byte is reported as a damaged file. The password is never stored.
- Left out of the backup on purpose: `account_id` (the account folder and the article database are
  not in the file, and an account id without its files would break the start), the caches, the daily
  counters, the SAF grants (`markdown_export_tree`, `markdown_export_queue`), the article database,
  the images and the logs.
- `BackupCryptoTest` (11 tests: round trip, header, no plaintext in the file, wrong password, cut
  file, stub, foreign file, newer version, changed salt, empty payload) and `BackupPayloadTest`
  (6 tests: JSON round trip, unknown keys, garbage, the type of every value, the exclusion list).
- Strings in English and Russian (`backup_*`), 28 keys each.

## [0.5.55] - 2026-12-24 — the interface language is picked inside the app

The Android screen "App language -> My News -> Русский" offered the regions of Russian (Belarus,
Kazakhstan, Kyrgyzstan, Moldova, Ukraine) with no Russia, and picking one changed nothing: the
per-app locale of the app was empty (`cmd locale get-app-locales com.agaruppa.mynews` -> `[]`),
so the app kept the device language, and the language list had no plain "Русский" row — the tap
only opened the region list.

- Settings -> **Language** (`SettingsPanel.Language`, right under Account): "System language" plus
  every language this build carries translations for. The pick is stored under `app_language`,
  applied by wrapping the base context of the application and of every activity
  (`AppLanguage.wrap`), and the activity is recreated at once — no restart of the app.
- The app is Compose on `ComponentActivity` with no AppCompat dependency, so
  `AppCompatDelegate.setApplicationLocales` is not used; with no stored pick the context is left
  untouched and Android's own per-app language keeps working.
- `res/xml/locales_config.xml`: Russian now carries its region `ru-RU` as well as `ru`, so Russia
  is in the system list; the languages that had a `values-*` folder but were missing from the file
  (be, da, hu, iw, ja, ko) are declared.
- `AppLanguageTest` (8 tests): the tag list, the fallback to the system language, the native
  language names, every translated `values-*` folder present in the list, and every English string
  present in `values-ru/strings.xml`.

## [0.5.54] - 2026-12-24 — launch crash after the update: the schema version is reconciled

**0.5.53 is broken and must not be installed: it dies on the first screen with
`SQLiteException: Can't downgrade database from version 38 to 37`.** 0.5.54 supersedes it.

The repository carries migrations 1..36, so SQLDelight generated schema version 37. A build
installed in between (`mynews-0.5.53-final.apk`, 2026-12-24 05:54) shipped a 37th migration that
never landed in the repository, and stamped `user_version = 38` into the phone's
`articles_<accountID>` database. Every later 0.5.53 install then opened a 38 database with a
37 driver, and `AndroidSqliteDriver`'s callback throws on downgrade by default.

- `37_ReconcileSchemaVersion.sqm` — a stub with no statements, so the generated schema version
  becomes 38. A database at 37 (every other user) is upgraded with nothing to apply; a database
  already at 38 (the phone that hit the crash) is left untouched. No DDL, no data loss.
- `AndroidDatabaseProvider` now overrides `onDowngrade`: it logs `androiddb:downgrade` with both
  versions and opens the database instead of throwing. A database from a future build keeps its
  rows and only loses what this build cannot read.
- The same intermediate build also left that phone without `translation_segments` — 0.5.54 logged
  "no such table: translation_segments" from `TitleTranslationWorker`. A database already at 38
  runs no migration at all, so `onOpen` puts the table and its two indexes back with
  `IF NOT EXISTS`: a no-op on every healthy database, and only the translation cache is lost.
- `AndroidDatabaseProviderDowngradeTest` (4 tests) pins the cases: 37 → 38 keeps its rows, a
  database stamped 38 by the intermediate build opens, a database one version ahead opens instead
  of throwing, and a database left without `translation_segments` gets the table back.

## [0.5.53] - 2026-12-24 — quota engine, step 3: the backing check runs once per channel

The rule "an article is in the current issue when it arrived at or after its own
channel's last pass that brought something" was re-derived on every row of every
list and count, as a correlated `NOT EXISTS (… articles arrived … refresh_passes …)`.
On the synthetic 200k-article database that subquery alone was 758 ms of the
1145 ms `countAll`.

- `refresh_passes` is now joined as a derived table that SQLite materialises once
  per statement: per channel it carries the mark and the newest arrival stamp
  behind it (`MAX(fetched_at)`). "Does any article back this mark" becomes one
  covering-index seek per channel instead of one per article.
- All 52 blocks in `articles.sq`, `articlesByStatus.sq`, `articlesByFeed.sq` and
  `articlesBySavedSearch.sq` are rewritten, `journalCurrentBatch` included.
  No migration and no new column: the rule stays in one place, so a mark written
  before its articles, an empty pass and a stale 0.5.42 stamp keep their old
  meaning in every order.
- Measurements on the same database (200k articles, 68 marks, 1407 in the issue):
  `countAll` 1145 ms → 228 ms, `journalCurrentBatch` 644 ms → 4.5 ms.
- `CurrentIssueTest` (7 tests) pins the rules: a mark no article backs is not a
  mark, an empty pass changes nothing, a new pass pushes the previous batch out,
  a mark written before its articles still pushes it out, an undated article stays
  in the issue, and the badge counts exactly what the journal shows.
- Known remainder: the list and count queries still scan `articles` — the OR over
  the 24-hour grace window and the reading list defeats the partial index. Getting
  `countAll` under 100 ms needs a maintained per-channel counter table; a UNION
  decomposition was measured and is slower (767–1219 ms) because the archive
  branch is scanned anyway.

## [0.5.52] - 2026-12-24 — quota engine, step 2: the list queries pick a plan

The quota condition left the bind parameters. Every list and count query now exists twice — with `articles.quota_hidden = 0` written into the SQL, and with no quota condition at all — and Kotlin picks one by the same `quotaBypass` flag it already had. With `OR :ignoreQuota` in the text SQLite cannot use the partial index `articles_quota_visible`; without it the list is an index scan with no temporary B-tree.

- Split all 25 quota predicates (`articles.sq` ×1, `articlesByStatus.sq` ×8, `articlesByFeed.sq` ×8, `articlesBySavedSearch.sq` ×8) into a `*Quota` and a `*NoQuota` pair. The old combined queries are gone. Verified with `EXPLAIN QUERY PLAN` on the synthetic 200k-article database: the list with a quota walks `articles_quota_visible` and reports no `USE TEMP B-TREE`.
- The footer "showing X of Y today" counted the hidden articles of both statuses. `countQuotaHidden` now copies the list's own predicate under the list's own status (All or Unread) and only adds `quota_hidden = 1`, so the footer cannot drift from the list above it.
- Mark all read, and marking read while scrolling, now take the ids without the quota filter. The quota is a view, not a read mark: before, the hidden articles stayed unread and came back in the hundreds as soon as the quota was lifted.
- The Articles stream counts its badge with the same priority set it draws (`main`, `important`). The set used to be spelled inside `articlesByStatus.sq` while the count took `:priorities` from the caller.
- `ensureQuotaState` no longer scans the table on every start: migration 36 adds a partial index on `articles(id) WHERE quota_day IS NULL`, and the pending-days probe is an index seek (0.03 ms against 113 ms on 200k rows).
- `articles.quota_rank` stays. Android 11 (minSdk 30) ships SQLite 3.28, and `ALTER TABLE DROP COLUMN` needs 3.35, so the column is left in place: it is not in the schema and nothing reads it.

## [0.5.51] - 2026-12-24 — quota engine, step 1: storage and recalculation

Daily quotas are now stored on the article itself (`articles.quota_day`, `articles.quota_hidden`) instead of being recomputed over the whole database with a temporary rank table.

- Migration 35 adds `quota_day` and `quota_hidden` (default 0) plus two indexes: `(feed_id, quota_day, published_at DESC, id DESC)` for one bucket, and a partial `(published_at DESC, id DESC) WHERE quota_hidden = 0` for the list. The backfill is batched and idempotent, and an interrupted backfill leaves every article visible.
- `quota_day` is the user's local day. It is written when the article is inserted (from `published_at`, or the day of arrival when a channel sends no date) and only rewritten by the backfill or by a time-zone change.
- A channel-day bucket is ranked on its own: `rank = 1 + newer unstarred articles of the same channel and day`, `quota_hidden = rank > daily_quota`. Inserting an article, starring or unstarring one, or changing a channel's quota recalculates only the buckets it touches. On 68 channels / 204k articles a full pass is 185 ms (was ~7 s), and one bucket is a single UPDATE.
- `resetQuotaRanks` / `resetQuotaRanksForFeeds` and the temporary `quota_ranks` table are gone. `recompute()` / `recomputeFeeds()` remain as thin wrappers for the backfill, a time-zone change and the manual "recalculate".
- Unstarring an article no longer hides it, and starring one gives its slot back to the channel.
- `FeedQuotaRankParityTest` is replaced by `FeedQuotaParityTest`: the bucket-at-a-time result must equal a whole-database pass over the same synthetic data.

## [0.5.50] - 2026-12-23

### Changed

- A manual refresh now shows the news as it arrives. A pass over 56 channels used to leave the list
  untouched for the whole eighteen seconds and re-read it only at the end; the list now re-reads
  itself while the pass is still running — at most once every second and a half, and only while the
  reader is at the top of the list and not scrolling, so nothing slides out from under him. Scrolled
  down, the list keeps its position and catches up when the pass ends.

- A channel that has not answered in eight seconds no longer holds the pass. The wait has a
  deadline; the channel that missed it writes nothing and is fetched again by the next pass, so its
  conditional GET stays where it was.

- The pass mark is written once per pass instead of once per channel. It was committed after every
  channel — 56 times for 56 channels, each asking the articles table which channels had brought
  anything — and is now one call with the whole list of covered channels at the end of the pass.

- A tap on refresh while a pass is running says "a refresh is already running" instead of doing
  nothing in silence.

- A refresh less than a minute after the previous one says "everything is fresh" instead of running
  a second full pass over every channel. The double tap and the pull right after a pass no longer
  cost another eighteen seconds.

### Fixed

- A channel whose name could not be resolved (`UnknownHostException` — a resolver waking up, a radio
  coming back from sleep) is retried once after 300 ms inside the same pass instead of waiting for
  the next one. Ten channels a pass were lost to that.

### Tests

- The progress throttle lets the first channel through and drops the ones inside its interval.
- A pass over several channels commits the pass mark once, with every covered channel.
- A manual refresh under a minute after a pass reports "already fresh" and fetches nothing.
- A channel that never answers is cut off at the deadline, writes no conditional GET, and the pass
  ends without waiting for it; the other channels' articles are stored.
- A channel that fails with `UnknownHostException` is fetched a second time, and a channel that
  fails twice is not retried a third time.

## [0.5.49] - 2026-12-23

### Fixed

- A manual refresh takes seconds instead of five minutes. The per-channel daily quota was re-ranked
  with one SQL statement whose write-back read the new rank through a correlated subquery, so SQLite
  re-ran the whole ranking for every article it updated — 68 channels, about 200k articles, 375 s of
  the pass. The ranks are now computed once into a temporary table keyed by article id and written
  from there: the same numbers, bit for bit, in 0.46 s. The ranking is the same as before — "no more
  than N articles a day per channel" over the whole history, newest first inside the channel's own
  calendar day, everything past N hidden, starred articles never ranked.

- A refresh no longer re-ranks channels that brought nothing. The quota pass now covers only the
  channels the pass really delivered articles to, and a database with no quota set anywhere skips the
  ranking altogether instead of clearing every rank on every refresh.

- A single slow channel can no longer hold a fetch slot for minutes: the HTTP client now has a 30
  second ceiling on a whole request (connect, read and write timeouts still apply to each step).

### Tests

- Rank parity: the old and the new ranking are run over the same synthetic database (68 channels,
  200k articles, different quotas, starred and undated articles) and every rank is compared; a
  performance test asserts the pass stays under two seconds on that database.

## [0.5.48] - 2026-12-23

### Changed

- Every settings screen now follows one Material 3 standard. The panel title is the standard small
  top app bar (titleLarge, 22 sp) instead of the 28 sp headline of a large bar, so "Отображение и
  облик" no longer looks like a page heading and the gap between the back arrow and the title is
  gone.

- One list row for the whole settings tree: the title in bodyLarge, the subtitle in bodyMedium on
  onSurfaceVariant, a 56 dp minimum height, the Switch, checkbox or chevron in the trailing slot
  and the same 16 dp inset everywhere. Section headings are titleSmall in the primary colour,
  sections are separated by 24 dp and a divider, and rows inside a section carry an inset divider.
  That covers Settings, Display & Appearance, Article List, Reader, E Ink, AI and translation,
  Notifications, Maintenance, Advanced, Account, About and the pickers they open.

- The theme row of Display & Appearance is a settings row now instead of a text field whose borders
  were painted transparent: the preview thumbnail in MaterialTheme.shapes.small, the theme name as
  the title and a dropdown arrow, opening a Material 3 dropdown menu.

- The theme mode control is a Material 3 single-choice segmented button group: equal widths and a
  single line of labelLarge per option, so "Как в системе" no longer wraps onto two lines in
  Russian.

## [0.5.47] - 2026-12-23

### Changed

- The interface has a face of its own: Inter, the font the reader already ships, is now the font
  of the whole app. The type scale is the full Material 3 one (display, headline, title, body,
  label) laid on Inter; sizes and line heights are unchanged, the letter spacing is tightened to
  Inter's own metrics, and the reader and the app now share one file in the APK.

- Corners are a little softer: the Material 3 shape scale steps up to 6 / 10 / 14 / 20 / 28 dp
  from the stock 4 / 8 / 12 / 16 / 28. Nothing about the layout or the colours of the theme moved.

- Removed: eleven unused colour palettes (Nord, Catppuccin, Tako, Yotsuba, GreenApple, TidalWave,
  Strawberry, Lavender, MidnightDusk, TealTurqoise, DynamicPureBlack) and the leftover template
  `colors.xml` — none of them was reachable from the app.

## [0.5.46] - 2026-12-23

### Fixed

- Scrolling the journal issue no longer stutters. The card paid for its cover three times over: two
  clips on the picture, a separate dim layer on the image alone and a full-size gradient box drawn
  over it for every card in the issue, a menu composed for every card whether open or not, and a
  cover decoded at its own full resolution and scaled down on every frame. The media block is now
  one layer (shape, clip and dim together) with the gradient drawn by the picture's own node, the
  menu is built only while it is open, the cover is decoded at the size the card draws it, and the
  list tells its rows apart by content type instead of animating each one in. The card looks the
  same as before.

- The list no longer ends in a screen of nothing. With mark-read-on-scroll on, the end-of-list box
  was as tall as the list's own viewport (675 dp on a phone) and the "All caught up!" line sat at
  its very bottom, out of sight. The box is now a fixed 160 dp and the line sits at its top, right
  under the last card.

### Changed

- Mark-read-on-scroll now closes the list. Scrolling marked only the rows that left the top of the
  viewport, so the last screen — in the plain list and in the magazine grid alike — stayed unread
  however far the reader scrolled. Once the list cannot move forward any more, the remainder up to
  the last row is marked read, on the same high-water mark. A short list that fits the screen and
  was never scrolled is left alone.

## [0.5.45] - 2026-12-23

### Changed

- Translation on the device is gone from the app entirely. The build no longer carries Google ML
  Kit: `com.google.mlkit:translate`, its companion `kotlinx-coroutines-play-services` (which came
  in only for the ML Kit task API) and the `MlKitTranslationEngine` behind them are removed, along
  with the dependency-injection bindings, the engine's tests and the "on the device" entry of the
  engine picker. Translation now runs on the two online engines only — the public Google endpoint
  that needs no key and no account, and a chat model with the owner's own key — and a translation
  saved earlier under the on-device engine is read as the online Google engine, never as "translate
  with nothing". The free release APK drops from 31.3 MB to 14.9 MB and no longer contains
  `libtranslate_jni.so`, `translate.properties` or any `play-services`/`firebase` class.

## [0.5.44] - 2026-12-23

### Fixed

- Unread articles are visible right after the upgrade from 0.5.42, without waiting for a refresh that
  brings something new. Version 0.5.42 wrote a pass mark for a pass that found nothing, and that row
  stayed in the database when 0.5.43 stopped writing such marks — the journal read the mark as a
  real boundary, found no article arrived after it and showed an empty issue while the sidebar still
  counted the unread rows. A mark that no article backs is now not a mark: a channel counts as marked
  only when it has at least one article that arrived at or after the mark
  (`articles_feed_id_fetched_at_index` makes the check an index seek). Such a channel is read exactly
  like a channel with no mark at all — its whole history in the issue, capped by the per-feed limit
  of three. The same guard sits in `journalCurrentBatch`, in `refresh_passes.marks` (the archive's
  boundary) and in every list and badge query, so the list, the badge, the issue and the archive never
  disagree about which channels have a mark. A pass that does bring articles — the normal case — is
  unchanged: the mark is honoured, the per-feed limit holds, a pass that brings nothing leaves the
  issue as it was.

## [0.5.43] - 2026-12-23

### Fixed

- The journal no longer shows an empty issue after a refresh that brought no news. The boundary of
  the current issue is the start of the last pass that actually BROUGHT articles to the channel, not
  the start of the last pass as such: a pass that comes back with nothing — no items at all, or only
  items already stored — leaves the mark where it was, so the issue the owner is reading stays
  exactly as it was instead of turning empty while the sidebar still counts hundreds of unread rows.
  The same boundary cuts the archive, so an empty pass no longer moves the list into the archive
  either. A channel with no mark at all (never refreshed in this database, or only ever refreshed
  with an empty result) is the current issue in full, capped by the per-feed limit — the same rule
  the list queries already follow with `refresh_passes.feed_id IS NULL`. The normal case — a pass
  that does bring articles — is unchanged: the per-feed limit, the order and the holding of read
  articles work as before.

### Changed

- The pass mark is committed at the end of a pass (`ArticleRecords.commitRefreshPass`) and only for
  the channels the pass brought at least one new article to; all four account delegates (local,
  Reader, Feedbin, Miniflux) take the stamp before their first fetch and commit it after their
  articles are saved.

## [0.5.42] - 2026-12-22

### Added

- The chat-model translation now cleans the article in the same request that translates it. Blocks
  that are not part of the article — adverts and promos, «подписывайтесь на наш канал/рассылку»,
  «читайте также» / related / «more from», cookie and consent banners, donation appeals, author
  bios and other service boxes — are answered by the model with an empty `h` (`""`) instead of a
  translation, and such a block is taken out of the finished HTML (`HtmlSegments.merge` →
  `Block.remove`: an emptied wrapper goes with it, and a hidden `<span hidden></span>` placeholder
  takes its place in the html — invisible to the reader, and it keeps the blocks on either side of
  the dropped one apart when the answer is laid out block by block again). No
  second request and no extra article text is sent: the instruction lives in the system prompt of
  the translation request (`ArticleTranslator.systemPrompt`), next to the existing rules and the
  JSON-only reply. The headline (`i = -1`) is never a block to leave out, and an empty answer for it
  leaves the source title exactly as a blank answer always has.
- A fuse on the cleanup (`ArticleJunkGuard`, capy). The model is told never to empty the headline or
  the opening of the article and never to leave out more than a third of the blocks of one answer;
  the app does not take the model's word for it. The first two blocks of the body and the headline
  are never dropped, and no pass leaves out more than 40% of the blocks of the body
  (`MAX_DROPPED_PERCENT`): when the model names more than that — ten blocks emptied out of ten, a
  model that is not picking adverts any more but emptying the article — the whole set is refused,
  every block keeps its own words, and the pass answers as a blank one always did (nothing stored,
  nothing shown as translated). A refused empty answer is never written into the cache, so the next
  pass asks again instead of reading a drop the fuse would not allow.
- A dropped block is written into `translation_segments` as an `OK` row with an empty text — the
  cache row a translation gets, holding the answer «not part of the article». No new status, no new
  column, no migration: `TranslationSegmentStatus.OK` already exists and `TranslationRecords` reads
  the row back as it wrote it. The next open of the article leaves the block out without asking the
  model (`ArticleTranslator.fillFromCache`), the reader's cached path does the same
  (`ArticleViewModel.maybeShowCachedTranslation` → `HtmlSegments.merge`), and `TranslatedLinesSource`
  treats the empty row as an absent line (the headline is never dropped, so no line of the list can
  disappear). `HtmlSegments.merge` reads exactly the empty string as a drop; whitespace that is not
  empty (`"  "`) is still a blank answer and keeps the original words, as the existing test says.
- Observability: the `article_translation` journal line gained `empty_answers=` (blocks the model
  answered with an empty `h`), `dropped=` (blocks really left out) and `empty_kept=` (empty answers
  the fuse refused), `TranslationResult.dropped` (the indices, the headline never among them) and
  `TranslationProgress.dropped`. The chain reports `dropped=` on its own line
  (`translation_chain`), and `TranslationCoordinator` pairs the answer with the source in article
  order so the blocks a model dropped are taken out by the chain, kept out of `translated` and
  handed to the next engine as an empty answer if one is asked.
- JVM tests (`ArticleTranslatorTest`): an empty answer takes the block out and leaves the rest; a
  dropped block is not asked again and stays out of the next pass; the headline is never dropped
  even when the model empties it; the opening blocks are never dropped; a model that empties too
  much leaves the article whole; drops up to 40% are allowed and one more is refused; the fuse as a
  pure function; the system prompt asks for an empty `h` and names the headline, the opening and the
  third-of-a-batch cap. `HtmlSegmentsTest`: an empty answer takes the block and its emptied wrapper
  out and leaves the neighbours translated; a dropped block leaves its neighbours apart when the
  answer is read back (the count the chain relies on); an empty answer never empties the title.

### Not changed

- Google (`GoogleGtxEngine`) and ML Kit (`MlKitTranslationEngine`) are untouched: they translate
  text, have no way to say «this is not the article» in their answers, and the owner asked for the
  cleanup in the LLM engine. Their blocks still go through the same `HtmlSegments.merge`, which
  never sees an empty answer from them (ML Kit already skipped blank answers, Google's
  `googleAnswerIsTranslation` never stores one).
- The headline pass (`TitleTranslator`), `LlmClient`, parallel batches, timeouts, the budget, the
  settings and the database schema are untouched.

## [0.5.41] - 2026-12-22

### Fixed

- The headline pass walks the same articles the folder list shows. `AccountTitleSource.articleIDs`
  asked the account for `ArticleFilter.default()` — the Articles filter — and that filter reads
  `articlesByStatus.sq`, whose `findArticleIDs` kept the hard-coded `feeds.priority IN ('main',
  'important')`. A folder list has drawn every priority since 0.5.36
  (`ArticlePagerFactory.folderSource`: `FeedPriority.FEED`), so a channel the server marks `feed`
  (the arXiv cs.AI feed of the folder «AI News») was on the screen and never in a pass: it was
  dropped by the priority clause before the pass saw it, while the report said `rows=300 …
  remaining=0` over MacRumors rows of the main stream only. The priority is a parameter of the
  query now (`ByArticleStatus.unreadArticleIDs`, `ArticleRecords.unreadArticleIDs`,
  `Account.unreadArticleIDs`, default the main/important pair the Articles filter draws) and the
  title pass asks for `FeedPriority.FEED` — every article a folder list shows.
- The pass reads the whole unread list, not the first five hundred ids of an unordered query.
  `findArticleIDs` had no `ORDER BY` at all and `AccountTitleSource` cut the answer at 500 ids
  (`SCAN_LIMIT`), so what the pass walked was whatever the planner handed out; the ids now come
  back newest first, as the list draws them, and the source hands over all of them.
- A row the cache has already settled no longer takes one of the `MAX_TITLES` places of a pass.
  The first three hundred rows of the list — all of them already translated or already in the
  target language — filled a pass, it ended with `rows=300 remaining=0` and never looked at a row
  below them; a list could be frozen that way for ever. Rows whose every line the cache has settled
  (translated, `SAME_LANGUAGE` whose letters agree, or `UNSUPPORTED`) are counted
  (`settled_rows=`) and skipped; the cap counts rows with work to do. A `SAME_LANGUAGE` row whose
  letters contradict the verdict is still taken back and asked again (0.5.38).
- `remaining=` no longer reports zero while rows are left. What the cap leaves of the list is
  counted (`left_rows=`) and added to `remaining`, so the worker chains the next chunk instead of
  stopping on a list that still has untranslated rows.
- Every remaining folder path walks the priorities the folder list draws. `ArticleRecords` kept
  `FeedPriority.CATEGORY` for a folder in four more places while the folder list and its badge have
  used `FeedPriority.FEED` since 0.5.36: `unreadArticleIDs` ("mark all read", mark-read-on-scroll),
  `countUnread` (the badge counted fewer articles than the list showed), `neighbors` (the next
  article of a folder skipped its `feed`-priority channels) and `countQuotaHidden` (the quota footer
  was counted over the wrong set). All four are `FeedPriority.FEED` now.

### Added

- The pass report says where its rows came from and what it was looking at: `rows_feeds: top=
  arXiv cs.AI[feed]=37, MacRumors[main]=12 … (of N channels) priorities: feed=…, main=…`,
  `rows_first=<article_id> "<headline>"`, `scan_ids=`, `settled_rows=`, `left_rows=`. Two more
  lines are appended by the runner: `unread: articles_default(main,important)=… all_priorities=…
  list(folder/"AI News"/UNREAD)=…` and `folder_sample: article_id=… feed="arXiv cs.AI"[feed]
  title_raw=… hash_write=… engine_out=… list_hit=… list_text=…` — the first article of the list the
  owner was last on, traced to what the list draws.
- JVM tests: `TitleTranslationWorkerTest` — "rows the cache already holds do not take the places of
  a pass", "what the cap left is remaining work for the next pass", "the report names the channels
  and the priorities of the rows".

## [0.5.40] - 2026-12-22

### Fixed

- "One engine for everything" is now the engine the headline pass really uses. The settings screen
  in `single` mode shows one row — the article engine — and hides the feed row; the headline pass
  read the stored feed key, which for an install that had never picked one was not stored at all and
  therefore the build's default (Google). Switching the mode wrote the mode and nothing else, so the
  owner's report of 0.5.39 — «Режим движка: Один движок на всё», model `deepseek-chat`, key stored,
  target `ru` — came out as `picked=google answered=google`, `rows=300 sent=225 titles=113
  summaries=112 failed=0`, and the list stayed English. The mode is now read where the engine of the
  pass is read (`AppPreferences.storedFeedEngine` → `feedEngineInMode`), so in `single` the feed
  engine IS the article engine and a feed key left over from an earlier `mixed` choice (or a key
  that was never stored) can no longer win over the engine the screen shows. Switching to `single`
  also writes the feed key to the engine the single row displays, so the hidden key cannot drift
  while it is hidden.
- The settings say which engine the headline pass uses. Under the engine picker the screen now
  reads «Движок прохода по заголовкам: …», and if the mode promises one engine and the two stored
  answers still disagree the line is shown in red with «Выберите движок ещё раз». The pass report
  gained `mode=single|mixed` on its engines line.
- An answer of the Google endpoint that is the line itself is no longer written down as a
  translation. `GoogleGtxEngine` stored every non-blank answer as an `OK` row of
  `translation_segments` and counted it in `translated`: the endpoint answers the text unchanged
  when the languages of the request are the same (and answers a name or an abbreviation with
  itself), so the pass could report `titles=113 summaries=112 failed=0` over lines that were never
  translated, the list read those rows as translations and drew the English headline, and
  `hasMissing` saw nothing left to ask for — the line was frozen. An answer equal to the source for
  a line that carries none of the target language's script (`googleAnswerIsTranslation`) is now not
  a translation: nothing is cached, the line keeps its own words and the pass says how many such
  answers it got (`untranslated=` in the report, `cached_same`/`cached_unsupported` on the Google
  journal line).
- The Google engine reads the status of a cached row it is about to reuse. `translateArticle` took
  any row of the engine whatever its status and counted it in `translated`, so a `SAME_LANGUAGE` row
  (the block's own words) came back as a translation the endpoint never made. Only `OK` rows are
  translations now; a settled block keeps its own words, is counted (`cachedSame`,
  `cachedUnsupported`) and is not sent again.
- The journal — the cards layout of the unread list — follows the translation cache. It built its
  cards in the same read as the issue and never looked at `translation_segments` again, so a pass
  that translated the headlines wrote them down while the cards already on the screen kept the
  English ones until the filter changed or the app restarted; the paged list has always followed the
  cache (`withTranslatedItems`). The view model now exposes the cache's own counter
  (`translationVersion`) and `ArticleListJournal` rebuilds its cards when it moves, without
  reloading the issue.

- A cached `SAME_LANGUAGE` verdict no longer freezes a line whose own letters contradict it, on the
  decision as well as in the cache. The language decision is taken on the row's sample — the
  headline glued to the first lines of the excerpt — and a Russian excerpt under an English
  headline named the target for the whole row: the headline was settled as `SAME_LANGUAGE` on every
  pass (written down again, or read from the cache), which is how `stale_same=0` came out of a pass
  whose headlines were all English. A line with none of the target's script is now sent, unnamed,
  and never written down as the target; a stale row is deleted (`TranslationRecords.deleteSegment`)
  and asked again, so a list frozen by the old rule recovers by itself on the next pass.
- The translation cache is pruned by itself. `TranslationRecords.deleteOlderThan` was never called
  from the app, so `translation_segments` only ever grew; every headline pass now drops the rows
  older than thirty days (`TitleTranslator.CACHE_RETENTION_DAYS`, starred articles kept by the query
  itself) and says how many it dropped in the report (`pruned=`).
- The headline pass no longer trusts a model answer that renumbered every segment. The positional
  reading added in 0.5.39 was unbounded: an answer of the right length with indices that match
  nothing was still written into the cache position by position. It is taken now only when the
  answer carries exactly one entry per segment with distinct indices, at least one index lines up
  (or there is one segment in the batch), and otherwise the batch is asked again — a wrong answer is
  never stored under a guessed hash.

### Added

- The pass report traces one or two headlines of the pass all the way to what the list draws:
  `sample 1: "Learning Action-Conditioned…" hash=… cache=OK/google/"Изучение…" list="Изучение…"` —
  the line, its cache key, the row the pass engine's cache holds for it (status, engine, text) and
  the text the list picks through `findByHashesAnyEngine` (`none` when the cache holds nothing). Two
  lines are enough to tell "the engine wrote nothing" from "the engine wrote the line itself" from
  "the list cannot see the row". The report also carries `untranslated=` and `mode=`, the stage
  counters of the pass (`sent`, `received`, `parsed_ok`, `unchanged`, `persisted_ok`, `readback_ok`,
  `ui_translated`), the raw and effective settings it ran with (`cfg: engine_mode=…
  stored_feed_engine=… stored_article_engine=… effective_feed_engine=… effective_article_engine=…
  target_language=… trigger=… language_filter=… reason=…`), what the two buckets held
  (`buckets: skipped_by_alphabet=… (titles=… summaries=… sample=…) cached_same=… … rows_first=…`)
  and the cache itself (`cache: rows=… ok=… same_language=… unsupported=… bytes=… oldest=… newest=…`).
  The settings screen shows the cache numbers read-only; there is no manual button — the pass prunes
  the cache by itself.
- A JVM test on each cause: `SingleEngineFeedTest` (the engine of the feed in `single`/`mixed`, the
  report's `mode=`/`untranslated=`/`sample` lines), `GoogleAnswerTranslationTest` (an answer that is
  the line itself is not a translation) and `HeadlineCacheKeyTest` (the headline key is the same on
  both ends of the pass, and a `SAME_LANGUAGE` row is not a translation for the list).

## [0.5.39] - 2026-12-22

### Fixed

- A headline no longer stays in its own language because the model renumbers its answer. The
  headline is the one segment a request sends with a negative index (TITLE_INDEX = -1), and the
  prompt itself taught the model that an entry looks like i:0 — a provider that answers 0, 1, 2
  for the segments it was given as -1, 0, 1, that answers a single headline with i:0, or that drops
  i altogether left ArticleTranslator.classify with no entry for the title. The body (indices 0, 1,
  2) was translated and cached normally; the title was reported as a missing segment, split off and
  asked alone, where the same answer failed the same way, so nothing was ever written into
  translation_segments for it: the list drew the original headline through every pass and after
  opening the article, while the article body came back translated. An answer that carries one
  entry per segment sent but whose indices do not line up is now read in the order the segments
  were sent, and the prompt asks for the i to be copied as it arrived.
- The prompt names the rule: every i is copied exactly as it was given (a headline carries -1), the
  segments are never renumbered, one entry per segment in the order given.

### Added

- «Перевести заголовки сейчас» in the translation settings: the same pass the worker runs, in the
  screen coroutine and without WorkManager, writing the same title_pass_report and showing it at
  once. It tells "the worker never starts" from "the pass runs and finds nothing".
- The queue writes its own line into the preferences (title_queue_report, shown under «Последняя
  постановка в очередь»): time, queued, why, the mode and the target language of the ask.
- A pass that throws writes why=FAILED error=... message=... and the first stack line into
  title_pass_report instead of only answering Result.retry() in silence.
- TitleTranslationWorker is registered in Koin as every other worker of this app is (worker {});
  WorkManager here is built by Koin factory (the default initializer is removed from the manifest),
  so an unregistered worker relied on the reflection fallback alone.

## [0.5.38] - 2026-12-22

### Fixed

- A headline whose letters contradict the detector is no longer settled as "already in the target
  language". The platform language detector reads a short Latin headline on a Russian phone as
  Russian; `TranslationLanguageGate.decide` computed the alphabet verdict, saw the target's script
  is absent from the line (`AlphabetVerdict.NOT_TARGET` — "the text cannot be in the target
  language"), and then let the detector's answer win anyway. The headline was written into
  `translation_segments` as `SAME_LANGUAGE` under the feed engine, and from that moment every pass,
  the article and the list read that row and asked for nothing: the headline stayed in English for
  good, through every refresh and every forced pass, while the article body — other hashes — was
  translated normally. The letters now win: when the detector names the target for a text that has
  none of the target's script, the language is left unnamed (the chat model is given the line and
  answers an already-target segment unchanged; the on-device engine is not handed a source it
  cannot trust) and the line is sent, never written down as the target.
- A row already poisoned that way is taken back. The headline pass no longer trusts a cached
  `SAME_LANGUAGE` verdict for a line whose own letters prove the opposite: it deletes the row
  (`TranslationRecords.deleteSegment`) and asks the engine again, so a list that was frozen by the
  old rule recovers by itself on the next pass (`stale_same_language` in the journal).
- The list no longer draws a row that is not a translation. `TranslatedLinesSource` reads through
  `TranslationRecords.findByHashesAnyEngine`, which used to return any row of the target language
  whatever its status — a `SAME_LANGUAGE` (or `UNSUPPORTED`) row holds the source text itself, so
  the row looked translated and showed the original words, and the "rows are still missing" check
  (`hasMissing`) saw nothing to ask for. Only `OK` rows count as a translation now, and a line
  without one stays missing so a pass is requested.
- The headline pass has the chain behind it, as the body has. It called the picked engine directly
  and nothing else: a refused engine (a rejected key, a model the provider does not serve, a 429, a
  timeout) meant the body of the article was still translated by the next engine of the chain
  (LLM → Google → ML Kit) — a translated article over an original headline, pass after pass, with
  no error shown anywhere. A batch the picked engine cannot answer is now asked of the next engine
  of the chain (`title_translation:fallback`), and the pass remembers how far down the chain it had
  to walk so the rest of the pass goes straight there. A spent daily allowance is still not a
  reason to try another engine.

### Added

- The headline pass writes down what it did, where the owner can read it. Every pass leaves
  `title_pass_report` in the preferences — time, `why` when it did nothing, the engine picked and
  the engine that answered, `target`, `rows`, `examined`, `sent`, `titles`, `summaries`, what the
  cache had already settled (`same_language`, `cached_same`, `cached_unsupported`, `stale_same`,
  `skipped_by_alphabet`, `undetected`), `requests`, `failed`, `error`, `remaining`, `stopped`,
  `elapsed_ms` — and the translation settings (ИИ и перевод) show it verbatim under «Последний
  проход заголовков», never cut. The journal line `title_translation` carries the same numbers
  (`rows`, `examined`, `sent`, `target`, `picked`, `answered_by`, `fallback`, `elapsed_ms`).

## [0.5.37] - 2026-12-22

### Fixed

- Headlines were not translated at all. The chat-model client asks for a token ceiling of its
  own since 0.5.36 (`max_tokens: 4096` on every request); a provider whose answer spends tokens
  on something other than the text — a reasoning model reasons inside the same ceiling — cuts
  the answer at it, and the client reports a cut answer as `finish_reason=length`. The article
  pass turned that into one retry and then a server error, which the coordinator answered by
  falling back to the next engine of the chain, so a body still came out translated; the
  headline pass calls an engine directly, with no chain behind it, so every batch failed, nothing
  was cached, and the list stayed in its own language pass after pass. `max_tokens` is no longer
  sent unless a caller names a ceiling (as in 0.5.35), and an answer cut at a ceiling is no
  longer a lost batch: a batch of several segments is asked again in halves
  (`ArticleTranslator` `LENGTH` → `Outcome.Overflow`, the behaviour 0.5.36 described but did not
  have — it sent `LENGTH` to the same retry as a server error, and the dead `maxTokensFor` helper
  was never passed to the client).
- A headline batch that fails for any other reason is no longer lost either. `TitleTranslator`
  asks each line of the failed batch on its own — a single line is the shape the pass has always
  translated a headline in — and a one-line request is counted as translated when the engine
  answers with a non-blank title other than the source, not only when its own count is above
  zero. The journal says which of the two happened: `stage=batch_error` or `stage=single_error`
  with the error name, next to `stage=batch_mismatch`.

### Changed

- Headline batches go out in waves. A pass over the list sent one request at a time; a list of a
  hundred rows was a chain of short requests that added up to most of the pass's own budget. The
  batches of a phase now travel four at a time (`TitleTranslator.PARALLEL_BATCHES`), each on
  `Dispatchers.IO`, each counting into its own copy of the pass's numbers which is folded back in
  the order the batches were built — so nothing of the pass (its counts, its error, the deadline,
  the allowance switch) is written from two coroutines at once. What a wave does is what one
  request did before: a batch that does not come back in as many parts as it was sent is asked
  for line by line, a spent allowance or a passed deadline ends the pass as before, and the
  on-device engine keeps one line per request.
- The headlines keep being worked on while the reader reads. A pass used to be asked for only
  after a refresh; now opening an article asks for one too (`ArticleViewModel.load`), and the
  article list asks for one when the rows it drew had no translation in the cache
  (`TranslatedLinesSource.hasMissing`, a memory read — no query). The list asks at most once
  every twenty seconds and WorkManager keeps a single job of that name, so the ask is cheap.
- A pass that stops with lines still waiting chains the next one, not only when it hit its
  deadline: the report now carries `remaining` (lines prepared and never sent), and the worker
  chains when anything is unfinished, something was translated, and the daily allowance was not
  the reason it stopped. A pass that translated nothing (no language, no engine, no lines) never
  chains, so a useless loop cannot start.
- The first batch of an article is small on purpose: the headline and the first two or three
  blocks (at most four blocks and 800 source characters, `ArticleTranslator.firstBatch`) go out
  alone and land first, and the rest of the article follows in the waves of 0.5.36. The order of
  the blocks in the result is unchanged.
- The article is shown as it is translated. The chat-model engine reports every batch that
  landed in the cache (`TranslationRequest.onProgress`), and the reader replaces the finished
  blocks in place while the rest keeps its own words; the top bar counts the blocks that are in
  (`TranslationUiState.TRANSLATING(translated, total)`). The article is repainted at most three
  times a second, and if a pass ends with nothing translated at all the article goes back to its
  own words.
- The coordinator's pass limit is three minutes instead of one, and the bound of a single request
  is inside the engine: the chat model reads one request with a thirty-second timeout (was
  ninety), Google has its own twelve seconds. A pass of ten or more batches of an article no
  longer runs into the limit half-way and sends the rest to the next engine of the chain.

## [0.5.36] - 2026-12-22

### Changed

- Translation is segmented by block, not by text node. A segment used to be one
  visible text node of the body, so a sentence cut by inline markup — a link, a
  bold word, an italic aside — went to the engine as three unrelated fragments and
  came back with its agreement broken, and a subheading went on its own without
  the paragraph it belongs to. A segment is now the whole content of a block
  (`p`, `li`, `h1–h6`, `blockquote`, `td`, `dd`, `dt`, a `div` or any container
  without block children), inline markup included, and `HtmlSegments` treats the
  source markup as authoritative when the answer goes back in: the tags and
  attributes of the source win, and an answer that adds or drops a tag falls back
  to its plain words. Blocks are never mixed, images and `<br>` split a block
  instead of entering one, `script/style/code/pre/svg` and hidden elements are
  still skipped, and the cache table and its keys are unchanged — the hashes of
  blocks that carry inline markup differ from 0.5.35 and those blocks are simply
  translated once more.
- The chat-model engine passes a `max_tokens` ceiling (twice the source
  characters of the batch, 1024–8192) and reads `finish_reason`. An answer cut at
  the ceiling is no longer a Fatal on the first retry: the batch is asked again in
  halves. A provider that answers `content` as an array of parts, or as anything
  but a string, no longer throws out of the client — the parts are joined, and
  anything else is "no answer" that the caller already retries.
- Faster with the chat model: article batches are smaller (2000 characters, 8
  blocks) and go out three at a time in article order; the first batches — the
  ones the reader looks at — come back first, and a pass of an article fits in the
  coordinator's sixty seconds instead of running into it.
- An engine's refusal expires after ten minutes (`TranslationCoordinator`). It
  used to stand for the life of the coordinator, so one 429 or one timeout sent
  every later article of the session to the next engine and there was no way back
  but leaving the screen.
- The daily allowance is counted under one lock and a batch that would cross the
  limit is refused (`PreferencesTranslationBudget`): the read-modify-write lost
  increments when two passes ran together, and a batch used to be admitted at
  99 900 of 100 000. The counter is still one per day for every engine.

### Fixed

- An article list that could not be loaded is no longer an empty rectangle. The first
  load counted only `LoadState.NotLoading` as an answer, so `LoadState.Error` left
  the screen blank with the heading and the badge over nothing; the state now counts
  as loaded and shows "Couldn't load the articles" with a "Try again" button
  (`articles.retry()`).
- A folder («Теги») shows every feed of the folder, the same set its badge counts:
  the list asked for `main/important/category` while the badge counted all four
  priorities, so a channel the server marks `feed` was counted and never listed.
- The feed lookup of a folder is guarded: a throw there travelled out of the paging
  source factory and ended as `LoadState.Error` with nothing said about it.
- A page that puts the held rows back carries its `itemsBefore`/`itemsAfter` with it,
  so the pager's offsets no longer drift by the held rows.
- The article journal logs an unsupported filter instead of returning an empty list
  in silence.

### Added

- "Don't translate this feed" in the feed's menu
  (`translation_disabled_feeds`): the headline pass, the background body pass and
  the translation on open all skip the feed — no request, no detector, no budget.
- "Refresh on open" (`refresh_on_open`, off by default): the feeds are refreshed
  when the app is opened, at most once in fifteen minutes, instead of only on the
  planned refresh or a pull.

## [0.5.35] - 2026-12-17

### Fixed

- The unread list no longer loses the rows a scroll marked read. `markReadOnScroll`
  held them only after `Account.markAllRead`, and that write invalidates the list
  query at once: the pager reloaded the page while `_heldArticles` was still the
  previous (empty) list, so `HeldArticlesPagingSource` merged the page against
  nothing and the marked rows dropped out under the reader's finger — the owner's
  log on 0.5.34: `mark_read_on_scroll:marking count=3` → `held added=3 held=3` →
  `collect scrolledPastIndex=-1 highWaterMark=2 itemCount=7` (was 10); on 0.5.33
  16 → 7 → 0, and when the last unread row was marked the list showed only
  «All caught up!». The rows are now held before the status write
  (`holdThenMarkRead`), so the reload the write triggers already finds them and
  puts them back dimmed in the list's order. A failed write restores the held
  rows as they were and still reports `article_status_write_failed`. The
  `mark_read_on_scroll:marking`, `:held` and `:collect` events and their fields are
  unchanged; a new `mark_read_on_scroll:held:restore` event marks the rollback.
  `scroll_high_water_mark:clamp` is not part of the fault: it only lowers the mark
  when `itemCount` has already shrunk — it fires because the rows were lost, not
  the other way round.

## [0.5.34] - 2026-12-17

### Fixed

- A pull-to-refresh no longer marks the whole unread list read. `Account.refresh`
  used to take the previous issue — every unread article that arrived before its
  own channel's last pass — and mark all of it read, so in a channel that brought
  no new articles the previous issue was the entire unread list: one
  pull-to-refresh in the Unread filter emptied it (`read=1` and `last_read_at` at
  the moment of the refresh for every row). A refresh now changes no read flag at
  all. The journal issue and the archive are cut by the per-channel refresh pass
  marks alone (`startRefreshPass`, `refreshPassMarks`, `ARCHIVE_GRACE_HOURS`),
  and neither depends on `read`, so both keep working unchanged. The dead
  `previousIssueArticleIDs` query is gone from `ArticleRecords` and `articles.sq`.
- The `mark_read_on_scroll:baseline` event is now written when the list opens,
  even without touching it. The baseline was recorded only for an index above -1,
  and the first collect of a list opened at the top arrives with -1, so the event
  appeared only after the first scroll. A starting mark of -1 means "nothing is
  marked yet", not "no baseline": the baseline is fixed and logged on the first
  collect after an opening or a reset. Nothing is marked at that point — the mark
  still moves only when the list is scrolled above the baseline.

## [0.5.33] - 2026-12-17

### Fixed

- The list no longer jumps when a scroll marks an article read. The unread list
  marks a row read the moment it passes the top of the screen, and the query
  behind the list dropped it at once, so every card below moved up by one under
  the reader's finger. Two things changed: the mark now starts from the position
  the list opened at instead of -1, so nothing is marked until the reader really
  scrolls at least one card further (`mark_read_on_scroll:baseline`), and a row
  the scroll marked read stays in the open list, dimmed, until the next opening
  of the list, a filter change or a pull-to-refresh
  (`mark_read_on_scroll:held`, `mark_read_on_scroll:held:clear`). The journal
  issue is a snapshot and already kept its rows; it now dims them too. The mark
  itself, its range and the `mark_read_on_scroll:*` and
  `scroll_high_water_mark:*` events are unchanged.

## [0.5.32] - 2026-12-17

### Changed

- Background title translation, larger headline batches: a pass of 69 headlines
  and 69 excerpts used to travel in batches of up to 20 lines and 1200
  characters, which came to 137 batched lines in 16 requests and about thirty
  seconds on Google. The batch ceilings are now 40 lines and 3500 characters,
  matching the 3500-character chunk ceiling the engines already work with, so
  the same pass makes roughly half as many requests. The engines and their own
  guards are unchanged: Google still takes at most 20 segments per request and
  splits a larger batch into several requests itself, and a batch whose answer
  does not come back in as many parts as were sent is still asked for line by
  line.

## [0.5.31] - 2026-12-17

### Changed

- Background title translation, batched: a pass used to ask the engine for every
  headline and every excerpt on its own — 108 headlines and 107 excerpts were
  215 requests and about forty seconds on the phone. On the engines that take
  more than one segment per request (Google and the chat model) the lines now
  travel in batches of up to 20 lines and 1200 characters: the first line of a
  batch goes in the title field, the rest as paragraphs of the body, and every
  answer is written back into the cache under the hash of its own text, exactly
  as a body segment always was. A batch whose answer does not come back in as
  many parts as were sent is asked for line by line instead of being shifted
  onto its neighbour. The on-device engine (ML Kit) translates one text per call
  and has no batch entry point, so a pass on it still asks line by line.
- Background title translation, headlines first: a pass used to take the
  headline and the excerpt of an article together, so a pass that ran out of its
  budget paid for the excerpts at the top of the list while headlines further
  down were never asked for. The pass now walks the whole list for headlines
  first and translates the excerpts afterwards, while the budget lasts. The
  language decision taken for a row is kept between the two walks, so the
  detector is not asked about the same words twice.
- The `title_translation` journal line gained two counters: `batched` (lines
  that travelled in a shared request) and `requests` (requests the pass made).

## [0.5.30] - 2026-12-17

### Fixed

- Article list: the empty space under the last card is gone. The list keeps only
  the bottom padding of the navigation bar; the extra tail spacer (120 dp) is
  removed from the journal, the plain list and the magazine grid (8 dp left where
  a tail item is part of the layout).
- Refresh speed: a local account now fetches up to 8 feeds at a time instead of
  4, and the HTTP client gives up sooner — 10 s to connect, 20 s to read or write
  instead of a flat 30 s — so one slow feed no longer holds the pull-to-refresh.
- Sidebar counters: the "All articles" number was counted by an SQL predicate
  whose AND/OR precedence dropped every article that had been marked unread again
  (`last_read_at` set). The predicate is now parenthesised explicitly: an unread
  count counts every article with `read = 0`, and the total matches the sum of the
  per-feed numbers.
- Unread filter: articles read in the current session no longer stay in the list
  as dimmed cards. The grace window (`last_read_at >= since`) is no longer applied
  to a status list, so the "Unread" filter holds unread articles only; the reader's
  next/previous neighbours keep the window so swiping back still works.

## [0.4.0] - 2026-11-20

### Added

- AI translation of articles: the article reader can translate a single article
  into the app language, in paragraphs, with a cache so the same text is never
  translated twice. Works against any OpenAI-compatible endpoint; the API key is
  kept in the Android Keystore. Without a key, the system translate intent is
  offered instead.
- AI settings panel: endpoint, model, target language and the API key.
- Incoming cleanup before articles reach the list: exact duplicates by
  normalised title within a feed are dropped, entries older than the configured
  age are skipped, over-long titles are shortened at a word boundary, and no more
  than a configured number of entries is taken from one feed per refresh. An
  optional built-in list of junk keywords (promo, sale, coupon and similar) can
  filter marketing posts.
- Per-channel daily quota: a feed can be limited to a chosen number of articles
  per local calendar day. Hidden articles are not deleted; a "Show all" row at the
  end of the list reveals them, and "Show less" restores the limit. Starred
  articles are always visible and never use up the quota.
- Maintenance settings: storage in use broken down by database, images, caches
  and translations; a cache size limit (500 MB by default, unlimited at 0); an
  article retention age (60 days by default); the time of the last cleanup and the
  space it freed; and a "Clean now" button.
- About screen: licence, third-party notice and a "What's new" dialog.

### Changed

- The version is now 0.4.0 (version code 7).
- Old articles, translation cache entries and cached images are cleaned up
  automatically in the background when the configured storage limit is exceeded,
  at most once an hour. The database is optimised after each cleanup.
- The effective article age limit is the stricter of the existing auto-delete
  setting and the new retention setting.

### Fixed

- Titles from feeds that put markup in the title are shortened without breaking
  on a word boundary, and duplicate entries with different GUIDs no longer appear
  twice in a feed.
