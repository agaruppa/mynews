# Changelog

All notable changes to My News are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

My News is a fork of Capy Reader (GPL-3.0). Changes made in this fork are listed
below; the upstream history is not reproduced here.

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
