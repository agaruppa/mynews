package com.capyreader.app

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.glance.appwidget.GlanceAppWidgetManager
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.svg.SvgDecoder
import coil3.video.VideoFrameDecoder
import com.capyreader.app.common.AppLanguage
import com.capyreader.app.common.FileLogging
import com.capyreader.app.diag.DailySnapshotWorker
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.refresher.BreakingNewsScheduler
import com.capyreader.app.refresher.RefreshScheduler
import com.capyreader.app.translation.TranslationEngines
import com.jocmp.capy.Account
import com.capyreader.app.ui.widget.HeadlinesWidgetReceiver
import com.capyreader.app.ui.widget.SpotlightWidgetReceiver
import com.google.android.material.color.DynamicColors
import okhttp3.OkHttpClient
import com.jocmp.capy.common.launchIO
import com.jocmp.capy.common.launchUI
import com.jocmp.capy.logging.CapyLog
import kotlinx.coroutines.MainScope
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.koin.workManagerFactory
import org.koin.core.context.startKoin
import java.time.LocalDate

class MainApplication : Application(), SingletonImageLoader.Factory {
    /**
     * 0.5.55: the interface language picked in Settings -> Language, applied to the application's
     * own context as well (notifications, widgets and the workers read their strings from it).
     */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguage.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        // 0.5.7: the journal goes to `filesDir/diag` and, when the device has one, to a second copy
        // in `Android/data/<package>/files/diag`, which `adb shell` can read on a release build.
        CapyLog.install(
            FileLogging(
                filesDir = filesDir,
                externalDir = getExternalFilesDir(null),
            )
        )
        DynamicColors.applyToActivitiesIfAvailable(this)

        startKoin {
            androidContext(this@MainApplication)
            workManagerFactory()
            setupCommonModules()
        }

        logAppStart()

        if (get<AppPreferences>().isLoggedIn) {
            loadAccountModules()
            get<BreakingNewsScheduler>().initialize()
            // P7: the planned refresh is raised at every start, not only while an account is added
            // or signed in to. A configured account used to lose its pass when the process was
            // killed before the account screen ran. The work is unique and kept, so a second start
            // does not add a second task and a change of interval still wins.
            get<RefreshScheduler>().initialize()
            ensureQuotaState()
        }

        // After the account modules: the launch snapshot reads the database through [Account].
        DailySnapshotWorker.schedule(this)

        loadWidgetPreview()
    }

    /**
     * M13: once per launch, so the journal shows the app was opened at all. The engine is the one
     * the build really uses (an untouched setting means the build's default, not "no engine"), and
     * the quota day is the local date the quota columns were last brought up to date.
     */
    private fun logAppStart() {
        val preferences = get<AppPreferences>()
        val engine = runCatching {
            get<TranslationEngines>().selectedOption(preferences.storedFeedEngine).id
        }.getOrElse { "unknown" }

        CapyLog.info(
            "app_start",
            mapOf(
                "version" to BuildConfig.VERSION_NAME,
                "code" to BuildConfig.VERSION_CODE,
                "quotaDay" to preferences.quotaComputedDay.get(),
                "engine" to engine,
            )
        )
    }

    /**
     * 0.5.51: the quota columns are brought up to date at launch, and only when there is something
     * to do — the day backfill for rows written before this build, or a full re-rank when the
     * device's time zone has moved. The local midnight no longer matters: an article's bucket is
     * the local day of its own date, written once and never moved by the clock.
     *
     * The local date is still recorded, so the journal can say when the quota was last checked.
     */
    private fun ensureQuotaState() {
        MainScope().launchIO {
            val preferences = get<AppPreferences>()
            val today = LocalDate.now().toString()

            try {
                get<Account>().ensureQuotaState()
                preferences.quotaComputedDay.set(today)
            } catch (e: Throwable) {
                CapyLog.error("quota_day_check", e)
            }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { get<OkHttpClient>() }))
                add(AnimatedImageDecoder.Factory())
                add(SvgDecoder.Factory())
                add(VideoFrameDecoder.Factory())
            }
            .build()
    }

    /**
     * [Docs](https://developer.android.com/develop/ui/compose/glance/generated-previews)
     *
     * On Android 17 the underlying `setWidgetPreview` binder call throws when the
     * receiver isn't a registered AppWidget provider in the current profile (e.g. a
     * private/work space), which would otherwise crash the app on launch.
     * See https://issuetracker.google.com/issues/488125748
     */
    private fun loadWidgetPreview() {
        MainScope().launchUI {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                val manager = GlanceAppWidgetManager(applicationContext)

                try {
                    manager.setWidgetPreviews(HeadlinesWidgetReceiver::class)
                    manager.setWidgetPreviews(SpotlightWidgetReceiver::class)
                } catch (e: IllegalArgumentException) {
                    CapyLog.error("widget_preview", e)
                }
            }
        }
    }
}
