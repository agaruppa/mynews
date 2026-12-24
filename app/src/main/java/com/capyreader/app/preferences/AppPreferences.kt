package com.capyreader.app.preferences

import android.content.Context
import androidx.preference.PreferenceManager
import com.capyreader.app.common.FeedGroup
import com.capyreader.app.common.ImagePreview
import com.capyreader.app.refresher.RefreshInterval
import com.capyreader.app.ui.articles.ArticleListFontScale
import com.capyreader.app.ui.articles.DefaultPaneExpansionIndex
import com.capyreader.app.ui.articles.MarkReadPosition
import com.capyreader.app.ui.articles.ShortNoteThreshold
import com.jocmp.capy.ArticleFilter
import com.jocmp.capy.ArticleStatus
import com.jocmp.capy.articles.CleanupOptions
import com.jocmp.capy.articles.FontOption
import com.jocmp.capy.articles.FontSize
import com.jocmp.capy.articles.SortOrder
import com.jocmp.capy.articles.TextAlignment
import com.jocmp.capy.news.BreakingNews
import com.capyreader.app.preferences.AndroidPreferenceStore
import com.jocmp.capy.preferences.Preference
import com.jocmp.capy.preferences.PreferenceStore
import com.capyreader.app.translation.TranslationDailyLimit
import com.capyreader.app.translation.feedEngineInMode
import com.jocmp.capy.preferences.getEnum
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.capyreader.app.ui.articles.MarkReadOnOpen

class AppPreferences(context: Context) {
    private val preferenceStore: PreferenceStore = AndroidPreferenceStore(
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
    )

    /** P7: the one-time move of the 0.5.8 engine key has been looked for already. */
    private var legacyEngineChecked = false

    /** One-time migration of pinned folders from StringSet to JSON array. */
    private var legacyPinnedFolderTitlesChecked = false

    val readerOptions = ReaderOptions(preferenceStore)

    val articleListOptions = ArticleListOptions(preferenceStore)

    val isLoggedIn
        get() = accountID.get().isNotBlank()

    val accountID: Preference<String>
        get() = preferenceStore.getString("account_id")

    val filter: Preference<ArticleFilter>
        get() = preferenceStore.getObject(
            key = "article_filter",
            defaultValue = ArticleFilter.default(),
            serializer = { Json.encodeToString(it) },
            deserializer = {
                try {
                    Json.decodeFromString(it)
                } catch (e: Throwable) {
                    ArticleFilter.default()
                }
            }
        )

    val refreshInterval: Preference<RefreshInterval>
        get() = preferenceStore.getEnum("refresh_interval", RefreshInterval.default)

    val crashReporting: Preference<Boolean>
        get() = preferenceStore.getBoolean("enable_crash_reporting", false)

    val themeMode: Preference<ThemeMode>
        get() = preferenceStore.getEnum("theme_mode", ThemeMode.default)
    
    val appTheme: Preference<AppTheme>
        get() = preferenceStore.getEnum("app_theme", AppTheme.default)
    
    val pureBlackDarkMode: Preference<Boolean>
        get() = preferenceStore.getBoolean("pure_black_dark_mode", false)

    val accentColors: Preference<Boolean>
        get() = preferenceStore.getBoolean("accent_colors", false)

    val openLinksInternally: Preference<Boolean>
        get() = preferenceStore.getBoolean("open_links_internally", true)

    val enableStickyFullContent: Preference<Boolean>
        get() = preferenceStore.getBoolean("enable_sticky_full_content", false)

    val refreshOnWiFiOnly: Preference<Boolean>
        get() = preferenceStore.getBoolean("refresh_on_wifi_only", false)

    /**
     * 0.5.36: refresh the feeds when the app is opened, not only when the planned refresh comes
     * round or the reader pulls the list. False by default — the app opened on what it already had.
     */
    val refreshOnOpen: Preference<Boolean>
        get() = preferenceStore.getBoolean("refresh_on_open", false)

    val reduceMotion: Preference<Boolean>
        get() = preferenceStore.getBoolean("reduce_motion", false)

    val eInkDefaultsApplied: Preference<Boolean>
        get() = preferenceStore.getBoolean("e_ink_defaults_applied", false)

    val paneExpansionAnchor: Preference<Int>
        get() = preferenceStore.getInt("pane_expansion_anchor", DefaultPaneExpansionIndex)

    /**
     * P14: how long the archive keeps an article -- 7, 30, 90, 180 days, a year, or never. One value
     * for the whole application, under one key, set from the archive screen's menu only; the feed
     * settings do not repeat it.
     */
    val archiveRetention: Preference<ArchiveRetention>
        get() = preferenceStore.getEnum("archive_retention", ArchiveRetention.default)

    fun pinFeedGroup(type: FeedGroup): Preference<Boolean> {
        return preferenceStore.getBoolean("feed_group_${type.toString().lowercase()}", true)
    }

    /** Folder titles pinned to the top of the navigation drawer, above the Folders section. */
    val pinnedFolderTitles: Preference<String>
        get() {
            migratePinnedFolderTitles()
            return preferenceStore.getString(PINNED_FOLDERS_JSON, "")
        }

    val badgeStyle: Preference<BadgeStyle>
        get() = preferenceStore.getEnum("badge_style", BadgeStyle.default)

    val aiEndpoint: Preference<String>
        get() = preferenceStore.getString("ai_endpoint", "")

    val aiModel: Preference<String>
        get() = preferenceStore.getString("ai_model", "")

    /**
     * Picked provider id (`LlmProvider.id`). Empty means "not picked yet": the panel then guesses it
     * from [aiEndpoint] and falls back to "Other".
     */
    val aiProvider: Preference<String>
        get() = preferenceStore.getString("ai_provider", "")

    /**
     * P1: one engine everywhere (`single`) or one for the feed and one for the article (`mixed`);
     * see [TranslationEngineMode].
     */
    val translationEngineMode: Preference<TranslationEngineMode>
        get() = translationOption(
            key = TRANSLATION_ENGINE_MODE,
            defaultValue = TranslationEngineMode.default,
            toId = { it.id },
            fromId = TranslationEngineMode::fromId,
        )

    /**
     * P1: the engine of the feed — the headlines and the excerpts the list shows. This key is the
     * only source of the answer: the 0.5.8 key is moved here once, by [migrateLegacyEngine], and
     * deleted, so nothing reads it again.
     */
    val feedEngine: Preference<TranslationEngineOption>
        get() {
            migrateLegacyEngine()

            return engineOption(FEED_ENGINE)
        }

    /** P1: the engine of the article body. The same one-time move as [feedEngine]. */
    val articleEngine: Preference<TranslationEngineOption>
        get() {
            migrateLegacyEngine()

            return engineOption(ARTICLE_ENGINE)
        }

    /**
     * The feed engine the owner picked, or null while nothing is stored: the build's own default
     * (`TranslationEngines.defaultOption`) then wins.
     *
     * 0.5.40: in "one engine for everything" the feed engine IS the article engine — the one row
     * the screen shows. The stored feed key used to win regardless of the mode, so an install that
     * picked the chat model for articles, switched the mode to single and never touched a feed row
     * that was hidden from it kept translating the headlines with the build's default (Google)
     * while the screen, the report of the settings and the reader all said "llm". The mode is read
     * here, in the one place the engine of the pass comes from ([feedEngineInMode]).
     */
    val storedFeedEngine: TranslationEngineOption?
        get() {
            val feed = feedEngine.let { if (it.isSet()) it.get() else null }
            val article = articleEngine.let { if (it.isSet()) it.get() else null }

            return feedEngineInMode(
                mode = translationEngineMode.get(),
                feed = feed,
                article = article,
            )
        }

    /** The article engine the owner picked, or null while nothing is stored. */
    val storedArticleEngine: TranslationEngineOption?
        get() = articleEngine.let { if (it.isSet()) it.get() else null }

    /** 0.5.40: what the headline pass translates with, written into its report (`mode=`, `feed=`). */
    val translationEngineModeId: String
        get() = translationEngineMode.get().id

    /**
     * P1: when a translation runs by itself — never, on open, on the button, or in the background
     * after a feed refresh; see [TranslationTrigger]. An install with nothing stored here answers
     * from [triggerFromWhen], so the one choice replaces the old pair — and the old "translate on
     * load" switch — without a migration pass.
     */
    val translationTrigger: Preference<TranslationTrigger>
        get() = translationOption(
            key = TRANSLATION_TRIGGER,
            defaultValue = triggerFromWhen(),
            toId = { it.id },
            fromId = TranslationTrigger::fromId,
        )

    /**
     * P1: whether a translation may run by itself after a feed refresh — the one place where that
     * is decided. It is exactly the [TranslationTrigger.BACKGROUND] answer, so "on open", "on the
     * button" and "never" all stop the pass and no second switch can disagree with it.
     */
    val translationAutoPass: Boolean
        get() = translationTrigger.get() == TranslationTrigger.BACKGROUND

    /**
     * M12: when a translation runs by itself — never, when an article opens, or in the background
     * after a feed refresh. Replaces the single "translate on open" switch; see
     * [migrateAutoTranslateOnOpen].
     */
    val translationWhen: Preference<TranslationWhen>
        get() {
            migrateAutoTranslateOnOpen()

            return translationOption(
                key = TRANSLATION_WHEN,
                defaultValue = TranslationWhen.default,
                toId = { it.id },
                fromId = TranslationWhen::fromId,
            )
        }

    /**
     * M12: whether articles already in the target language are translated too (`differ` keeps the
     * same-language check).
     */
    val translationLanguages: Preference<TranslationLanguages>
        get() = translationOption(
            key = "translation_languages",
            defaultValue = TranslationLanguages.default,
            toId = { it.id },
            fromId = TranslationLanguages::fromId,
        )

    /**
     * The language a translation is written in — always an explicit ISO 639-1 code ("ru", "en",
     * "de"). An empty string means "not picked": the engines never read it as the system language
     * (the phone says nothing about the language the owner wants the news in), and a pass without
     * it writes `why=NO_TARGET` and sends nothing. The first launch asks for the code once; the
     * answer is written here.
     */
    val translationTargetLanguage: Preference<String>
        get() = preferenceStore.getString("translation_target_language", "")

    /**
     * Whether the first-launch question "Переводить на:" was already shown. "Later" counts as an
     * answer: the flag is written then too, so the question does not come back on every start.
     */
    val translationLanguageAsked: Preference<Boolean>
        get() = preferenceStore.getBoolean("translation_language_asked", false)

    /**
     * 0.5.38: the last pass over the headlines as one short text — when, which engine answered,
     * what it looked at and what it came to. Written at the end of every pass and shown in the
     * translation settings as it is, so the owner can read (and photograph) what the pass did
     * instead of a phone log that cannot be reached.
     */
    val titlePassReport: Preference<String>
        get() = preferenceStore.getString("title_pass_report", "")

    /**
     * 0.5.39: the last time a refresh (or the list, or an article) asked for a pass over the
     * headlines, with the answer of the rule — `queued=true|false why=… trigger=… target=…`.
     */
    val titleQueueReport: Preference<String>
        get() = preferenceStore.getString("title_queue_report", "")

    /**
     * Characters of source text per local day. Zero disables the limit.
     *
     * The stored number is read through [TranslationDailyLimit.normalize]: a value that is not on
     * the ladder (37, from an older build that still accepted typed numbers) is read as the nearest
     * higher rung (20 000). This is the one place the setting is read, so the settings screen and
     * the budget always see the same limit.
     *
     * 3B: the unit is characters, not requests, so a fresh install starts at
     * [TranslationDailyLimit.DEFAULT] and an owner who chose "no limit" keeps it.
     */
    val translationDailyLimit: Preference<Int>
        get() = NormalizedIntPreference(
            delegate = preferenceStore.getInt("translation_daily_limit", TranslationDailyLimit.DEFAULT),
            normalize = TranslationDailyLimit::normalize,
        )

    /**
     * 3B: the daily counter, in characters. Keys of their own on purpose — the request counters
     * below are never read as characters, so a stored "5" of requests cannot become five characters.
     */
    val translationCharactersToday: Preference<Int>
        get() = preferenceStore.getInt("translation_characters_today", 0)

    val translationCharactersDay: Preference<String>
        get() = preferenceStore.getString("translation_characters_day", "")

    /** Unused since 0.5.20: the daily allowance is counted in characters. Kept, never re-read. */
    val translationRequestsToday: Preference<Int>
        get() = preferenceStore.getInt("translation_requests_today", 0)

    val translationRequestsDay: Preference<String>
        get() = preferenceStore.getString("translation_requests_day", "")

    /**
     * SAF tree the Markdown files are written into (M3). Empty means "no folder picked yet": the
     * export asks for one and the queue waits.
     */
    val markdownExportTree: Preference<String>
        get() = preferenceStore.getString("markdown_export_tree", "")

    /** Article ids waiting for the folder. A batch survives leaving the screen and a revoked grant. */
    val markdownExportQueue: Preference<Set<String>>
        get() = preferenceStore.getStringSet("markdown_export_queue", emptySet())

    /**
     * 0.5.36: the feeds whose text is left in its own language — no headline pass, no background
     * body pass, no translation when an article of the feed is opened. A set of feed ids, the shape
     * [markdownExportQueue] already has; a missing key is "no feed is excluded", so the default
     * behaviour is untouched.
     */
    val translationDisabledFeeds: Preference<Set<String>>
        get() = preferenceStore.getStringSet("translation_disabled_feeds", emptySet())

    /** Upper bound for what My News keeps on the device, in megabytes. */
    val storageLimitMB: Preference<Int>
        get() = preferenceStore.getInt("storage_limit_mb", 500)

    /** Read, unstarred articles older than this many days are deleted by maintenance. */
    val articleRetentionDays: Preference<Int>
        get() = preferenceStore.getInt("article_retention_days", 60)

    val maintenanceLastRunAt: Preference<Long>
        get() = preferenceStore.getLong("maintenance_last_run_at", 0)

    val maintenanceLastFreedBytes: Preference<Long>
        get() = preferenceStore.getLong("maintenance_last_freed_bytes", 0)

    /** M7: the pinned breaking-news block above the article list. */
    val breakingNewsEnabled: Preference<Boolean>
        get() = preferenceStore.getBoolean("breaking_news_enabled", true)

    /** Last answer of the breaking-news feeds as JSON, so the block has a first frame. */
    val breakingNewsCache: Preference<String>
        get() = preferenceStore.getString("breaking_news_cache", "")

    /** Epoch milliseconds of the last successful breaking-news refresh. */
    val breakingNewsFetchedAt: Preference<Long>
        get() = preferenceStore.getLong("breaking_news_fetched_at", 0)

    /**
     * P15: the feeds the pinned block reads, by feed URL. The default is the five feeds built into
     * the block, so an install that never opened the setting shows exactly what it showed before the
     * sources became editable. An empty set is a real answer — the owner unchecked every feed — and
     * is not turned back into the default.
     */
    val breakingNewsSources: Preference<Set<String>>
        get() = preferenceStore.getStringSet("breaking_news_sources", BreakingNews.FEEDS.toSet())

    /** P15: how many headlines the pinned block keeps. Three by default, as before. */
    val breakingNewsLimit: Preference<Int>
        get() = preferenceStore.getInt("breaking_news_limit", BreakingNews.LIMIT)

    /**
     * P7: the on-device model is needed and is not on the phone yet. Set by a headline pass that
     * could not translate for want of a model, cleared by the first pass that translates, and read
     * in two places: the pass waits for Wi-Fi instead of retrying every fifteen minutes, and the
     * list tells the owner that the model has to be downloaded.
     */
    val translationModelPending: Preference<Boolean>
        get() = preferenceStore.getBoolean("translation_model_pending", false)

    /**
     * P7: the on-device model really is on the phone — written by the pass after a translation went
     * through, read before a pass starts. Without it a local-engine pass has to download the model
     * first, and on mobile data there is nothing to try: the download waits for Wi-Fi and the pass
     * used to wait with it. Deciding this from the model itself, not from a flag only a failed pass
     * could set, is what makes the first pass on a fresh install say something instead of hanging.
     */
    val translationModelDownloaded: Preference<Boolean>
        get() = preferenceStore.getBoolean("translation_model_downloaded", false)

    /**
     * Local calendar date (ISO) the per-feed daily quota ranks were last computed for. On a new
     * day the ranks are recomputed at launch so yesterday's overflow stays hidden.
     */
    val quotaComputedDay: Preference<String>
        get() = preferenceStore.getString("quota_computed_day", "")

    /**
     * 0.5.58: Settings → «Очистка статей». The clean-up runs on the article the owner opened and
     * on nothing else — no pass over the feeds, no second request to the model — so these switches
     * only shape what that one pass is allowed to take out.
     *
     * All of them default to on, and the keys are ordinary preferences: the backup carries them
     * without a line of code ([com.capyreader.app.backup.SettingsBackup] takes every key it does
     * not exclude).
     */
    val cleanupEnabled: Preference<Boolean>
        get() = preferenceStore.getBoolean(CleanupPreferenceKeys.ENABLED, true)

    val cleanupShare: Preference<Boolean>
        get() = preferenceStore.getBoolean(CleanupPreferenceKeys.SHARE, true)

    val cleanupSubscribe: Preference<Boolean>
        get() = preferenceStore.getBoolean(CleanupPreferenceKeys.SUBSCRIBE, true)

    val cleanupRelated: Preference<Boolean>
        get() = preferenceStore.getBoolean(CleanupPreferenceKeys.RELATED, true)

    val cleanupNavigation: Preference<Boolean>
        get() = preferenceStore.getBoolean(CleanupPreferenceKeys.NAVIGATION, true)

    val cleanupShortBlocks: Preference<Boolean>
        get() = preferenceStore.getBoolean(CleanupPreferenceKeys.SHORT_BLOCKS, true)

    /** The six switches as the one object the clean-up and the translator read. */
    val cleanupOptions: CleanupOptions
        get() = CleanupOptions(
            enabled = cleanupEnabled.get(),
            share = cleanupShare.get(),
            subscribe = cleanupSubscribe.get(),
            related = cleanupRelated.get(),
            navigation = cleanupNavigation.get(),
            shortBlocks = cleanupShortBlocks.get(),
        )

    private fun migratePinnedFolderTitles() {
        if (legacyPinnedFolderTitlesChecked) return
        legacyPinnedFolderTitlesChecked = true

        val legacy = preferenceStore.getStringSet(LEGACY_PINNED_FOLDER_TITLES, emptySet())
        val currentJson = preferenceStore.getString(PINNED_FOLDERS_JSON, "")

        if (legacy.isSet() && currentJson.get().isEmpty()) {
            // порядок при миграции = порядок, в котором отдаёт хранилище; порядок важен только для новых закреплений
            val items = legacy.get().toList()
            currentJson.set(Json.encodeToString(items))
            legacy.delete()
        }
    }

    fun clearAll() {
        preferenceStore.clearAll()
        legacyPinnedFolderTitlesChecked = false
        legacyEngineChecked = false
    }

    /**
     * One-time move from the M11 switch to the M12 "when" list. The old switch meant exactly
     * "translate when an article opens", so a switch left on is written as `on_open`; a switch
     * left off is the M11 default, not a decision, so it must not bury the M12 default
     * ([TranslationWhen.default], also `on_open`) — nothing is written in that case and a fresh
     * install reads `on_open` too. The old key is deleted so nothing writes it again; a second
     * call leaves a stored answer alone.
     */
    private fun migrateAutoTranslateOnOpen() {
        val whenPreference = translationOption(
            key = TRANSLATION_WHEN,
            defaultValue = TranslationWhen.default,
            toId = { it.id },
            fromId = TranslationWhen::fromId,
        )

        if (whenPreference.isSet()) return

        val legacy = preferenceStore.getBoolean(LEGACY_AUTO_ON_OPEN, false)

        if (!legacy.isSet()) return

        if (legacy.get()) {
            whenPreference.set(TranslationWhen.ON_OPEN)
        }

        legacy.delete()
    }

    private fun engineOption(key: String) = translationOption(
        key = key,
        defaultValue = TranslationEngineOption.default,
        toId = { it.id },
        fromId = TranslationEngineOption::fromId,
    )

    /**
     * P7, the owner's note of 2026-11-22 (p. 179): the three 0.5.8 keys are not carried over, so
     * `translation_engine` is no longer read as a source of the engine. The value the owner stored
     * there is not thrown away: it is moved once into the two P1 keys that have nothing of their
     * own yet, and then the old key is deleted — the delete is also the mark that the move has been
     * made, so a second call finds nothing to move and no key can be read as a source again.
     */
    private fun migrateLegacyEngine() {
        // Once per instance: the getters below are read on every screen and every refresh, and the
        // move has nothing to do once the old key is gone.
        if (legacyEngineChecked) return

        legacyEngineChecked = true

        val legacy = preferenceStore.getString(LEGACY_ENGINE)

        if (!legacy.isSet()) return

        val engine = TranslationEngineOption.fromId(legacy.get())
        val feed = engineOption(FEED_ENGINE)
        val article = engineOption(ARTICLE_ENGINE)

        if (!feed.isSet()) feed.set(engine)
        if (!article.isSet()) article.set(engine)

        legacy.delete()
    }

    /**
     * P1: an install from 0.5.8 has nothing under [TRANSLATION_TRIGGER], so the answer is read from
     * what the old screens did store: `off` meant "never", while `on_open` and `background` keep
     * their own answer now that "in the background" is a value of its own. An install that kept the
     * old "translate on load" switch on also keeps translating after a refresh — that switch is
     * [TranslationTrigger.BACKGROUND] and must not be lost. Nothing stored anywhere reads as
     * [TranslationTrigger.default], so a fresh install translates nothing until the owner asks.
     */
    private fun triggerFromWhen(): TranslationTrigger {
        val whenPreference = translationOption(
            key = TRANSLATION_WHEN,
            defaultValue = TranslationWhen.default,
            toId = { it.id },
            fromId = TranslationWhen::fromId,
        )

        if (!whenPreference.isSet()) migrateAutoTranslateOnOpen()

        if (whenPreference.isSet()) {
            return when (whenPreference.get()) {
                TranslationWhen.OFF -> TranslationTrigger.NEVER
                TranslationWhen.ON_OPEN -> TranslationTrigger.ON_OPEN
                TranslationWhen.BACKGROUND -> TranslationTrigger.BACKGROUND
            }
        }

        // The old "translate on load" switch, default `true` as it shipped in 0.5.8; only a value
        // really stored under the key counts, so a fresh install is not read as "background".
        val legacyOnLoad = preferenceStore.getBoolean(LEGACY_TRANSLATE_ON_LOAD, true)

        return if (legacyOnLoad.isSet() && legacyOnLoad.get()) {
            TranslationTrigger.BACKGROUND
        } else {
            TranslationTrigger.default
        }
    }

    private fun <T> translationOption(
        key: String,
        defaultValue: T,
        toId: (T) -> String,
        fromId: (String) -> T,
    ): Preference<T> = preferenceStore.getObject(
        key = key,
        defaultValue = defaultValue,
        serializer = toId,
        deserializer = fromId,
    )

    class ReaderOptions(private val preferenceStore: PreferenceStore) {
        val pinToolbars: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_pin_top_bar", false)

        val fontSize: Preference<Int>
            get() = preferenceStore.getInt("article_font_size", FontSize.DEFAULT)

        /**
         * P8b: how many times the font size the line is tall. Set by its own row in the reading
         * settings, next to the font size.
         */
        val lineHeight: Preference<Float>
            get() = preferenceStore.getFloat("article_line_height", DEFAULT_LINE_HEIGHT)

        val fontFamily: Preference<FontOption>
            get() = preferenceStore.getEnum("article_font_family", FontOption.default)

        val topSwipeGesture: Preference<ArticleVerticalSwipe>
            get() = preferenceStore.getEnum(
                "article_top_swipe_gesture",
                ArticleVerticalSwipe.topSwipeDefault
            )

        val bottomSwipeGesture: Preference<ArticleVerticalSwipe>
            get() = preferenceStore.getEnum(
                "article_bottom_swipe_gesture",
                ArticleVerticalSwipe.bottomSwipeDefault
            )

        val imageVisibility: Preference<ReaderImageVisibility>
            get() = preferenceStore.getEnum(
                "article_image_visibility",
                ReaderImageVisibility.ALWAYS_SHOW
            )

        val enablePagingTapGesture: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_enable_paging_tap_gesture", false)

        val showTapZoneHint: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_show_tap_zone_hint", true)

        val enableEInkScrollbar: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_enable_e_ink_scrollbar", false)

        val enablePageTurnKeys: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_enable_page_turn_keys", false)

        val keepScreenOn: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_keep_screen_on", false)

        val enableHorizontaPagination: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_enable_horizontal_pagination", false)

        val titleTextAlignment: Preference<TextAlignment>
            get() = preferenceStore.getEnum("article_title_text_alignment", TextAlignment.default)

        val titleFontSize: Preference<Int>
            get() = preferenceStore.getInt("article_title_font_size", FontSize.TITLE_DEFAULT)

        val titleFollowsBodyFont: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_title_follows_body_font", false)

        companion object {
            const val DEFAULT_LINE_HEIGHT = 1.6f
        }
    }

    class ArticleListOptions(private val preferenceStore: PreferenceStore) {
        val backAction: Preference<BackAction>
            get() = preferenceStore.getEnum("article_list_back_action", BackAction.default)

        fun getSortOrder(status: ArticleStatus): Preference<SortOrder> {
            return preferenceStore.getEnum(
                "article_list_sort_order_${status.name.lowercase()}",
                legacySortOrder.get()
            )
        }

        fun getSortOrder(filter: ArticleFilter): Preference<SortOrder> {
            return getSortOrder(filter.status)
        }

        private val legacySortOrder: Preference<SortOrder>
            get() = preferenceStore.getEnum(
                "article_list_sort_order",
                SortOrder.default
            )

        val showFeedName: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_display_feed_name", true)

        val showFeedIcons: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_display_feed_icons", true)

        val showSummary: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_display_show_summary", true)

        val imagePreview: Preference<ImagePreview>
            get() = preferenceStore.getEnum("article_display_image_preview", ImagePreview.default)

        val layout: Preference<ArticleListLayout>
            get() = preferenceStore.getEnum("article_list_layout", ArticleListLayout.default)

        /**
         * How many articles one feed may put into a journal issue, counted per refresh: at most this
         * many of the articles a channel brought at its last refresh, the freshest by publication
         * date. 3 by default; 0 turns the limit off completely.
         */
        val journalPerFeedLimit: Preference<Int>
            get() = preferenceStore.getInt("article_list_journal_per_feed_limit", 3)

        /** Journal mode: one chronology ([ArticleListGrouping.TIME]) or articles by theme. */
        val grouping: Preference<ArticleListGrouping>
            get() = preferenceStore.getEnum(
                "article_list_grouping",
                ArticleListGrouping.default
            )

        val shortenTitles: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_display_shorten_titles", true)

        val fontScale: Preference<ArticleListFontScale>
            get() = preferenceStore.getEnum(
                "article_display_font_scale",
                ArticleListFontScale.default
            )

        val markReadButtonPosition: Preference<MarkReadPosition>
            get() = preferenceStore.getEnum(
                "article_list_mark_read_position",
                MarkReadPosition.default
            )

        val swipeStart: Preference<RowSwipeOption>
            get() = preferenceStore.getEnum("article_list_swipe_start", RowSwipeOption.default)

        val swipeEnd: Preference<RowSwipeOption>
            get() = preferenceStore.getEnum("article_list_swipe_end", RowSwipeOption.default)

        val swipeBottom: Preference<ArticleListVerticalSwipe>
            get() = preferenceStore.getEnum(
                "article_list_swipe_bottom",
                ArticleListVerticalSwipe.default
            )

        val confirmMarkAllRead: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_list_confirm_mark_all_read", true)

        val afterReadAllBehavior: Preference<AfterReadAllBehavior>
            get() = preferenceStore.getEnum(
                "after_read_all_behavior",
                AfterReadAllBehavior.default
            )

        val markReadOnScroll: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_list_mark_read_on_scroll", false)

        /**
         * When opening an article marks it read. The default is [MarkReadOnOpen.MANUAL]: the reader
         * no longer consumes an article just because it was opened - only an explicit "mark as
         * read" (or, on request, the end of the article) does.
         */
        val markReadOnOpen: Preference<MarkReadOnOpen>
            get() = preferenceStore.getEnum(
                "article_list_mark_read_on_open",
                MarkReadOnOpen.default
            )

        /**
         * The note filter of the list: a note with no text at all, and a note shorter than
         * [shortNoteThreshold]. Both start off - nothing is hidden until the owner asks for it.
         */
        val hideTextlessNotes: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_list_hide_textless_notes", false)

        val hideShortNotes: Preference<Boolean>
            get() = preferenceStore.getBoolean("article_list_hide_short_notes", false)

        val shortNoteThreshold: Preference<Int>
            get() = preferenceStore.getInt(
                "article_list_short_note_threshold",
                ShortNoteThreshold.default.length
            )

    }

    private companion object {
        const val TRANSLATION_WHEN = "translation_when"
        const val LEGACY_AUTO_ON_OPEN = "translation_auto_on_open"
        const val LEGACY_TRANSLATE_ON_LOAD = "translation_on_load"
        const val TRANSLATION_ENGINE_MODE = "translation_engine_mode"
        const val TRANSLATION_TRIGGER = "translation_trigger"
        const val FEED_ENGINE = "translation_feed_engine"
        const val ARTICLE_ENGINE = "translation_article_engine"

        /** The 0.5.8 key: read once by [migrateLegacyEngine], never as a source of the engine. */
        const val LEGACY_ENGINE = "translation_engine"

        const val PINNED_FOLDERS_JSON = "pinned_folders_json"
        const val LEGACY_PINNED_FOLDER_TITLES = "pinned_folder_titles"

    }
}

/**
 * A stored number read and watched through [normalize]. Writes go through unchanged: the screen only
 * offers ladder values, so what it saves is already on the ladder — the normalization exists for
 * numbers that reached the store another way (an older build, a restore from a backup).
 */
private class NormalizedIntPreference(
    private val delegate: Preference<Int>,
    private val normalize: (Int) -> Int,
) : Preference<Int> {
    override fun key(): String = delegate.key()

    override fun get(): Int = normalize(delegate.get())

    override fun set(value: Int) = delegate.set(value)

    override fun isSet(): Boolean = delegate.isSet()

    override fun delete() = delegate.delete()

    override fun defaultValue(): Int = normalize(delegate.defaultValue())

    override fun changes(): Flow<Int> = delegate.changes().map(normalize)

    override fun stateIn(scope: CoroutineScope): StateFlow<Int> = delegate.stateIn(scope)
}

/**
 * 0.5.58: the keys of Settings → «Очистка статей». Ordinary preference keys, so the backup carries
 * them without a line of code: SettingsBackup takes every key it does not exclude.
 */
object CleanupPreferenceKeys {
    const val ENABLED = "article_cleanup_enabled"
    const val SHARE = "article_cleanup_share"
    const val SUBSCRIBE = "article_cleanup_subscribe"
    const val RELATED = "article_cleanup_related"
    const val NAVIGATION = "article_cleanup_navigation"
    const val SHORT_BLOCKS = "article_cleanup_short_blocks"
}
