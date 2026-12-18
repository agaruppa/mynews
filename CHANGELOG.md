# Changelog

All notable changes to My News are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

My News is a fork of Capy Reader (GPL-3.0). Changes made in this fork are listed
below; the upstream history is not reproduced here.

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
