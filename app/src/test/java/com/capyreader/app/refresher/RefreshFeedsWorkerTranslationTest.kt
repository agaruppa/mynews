package com.capyreader.app.refresher

import android.app.Application
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.preferences.AppPreferences
import com.capyreader.app.preferences.TranslationEngineOption
import com.capyreader.app.preferences.TranslationTrigger
import com.capyreader.app.translation.TitleTranslationWorker
import com.capyreader.app.translation.TranslationEngines
import com.jocmp.capy.translation.TranslationEngine
import com.jocmp.capy.translation.TranslationRequest
import com.jocmp.capy.translation.TranslationResult
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The refresh queues the background translation with the engine the build really has. An untouched
 * picker means the build's default — the on-device engine where it is bound — so a build with ML Kit
 * and no chat-model key still queues a pass.
 */
@RunWith(RobolectricTestRunner::class)
class RefreshFeedsWorkerTranslationTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private lateinit var appPreferences: AppPreferences

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)

        appPreferences = AppPreferences(context).also { it.clearAll() }
        appPreferences.translationTrigger.set(TranslationTrigger.BACKGROUND)
        // A pass needs a picked target language: an empty setting no longer means "the system's".
        appPreferences.translationTargetLanguage.set("ru")
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `an untouched picker on a build with the on-device engine queues a pass without a key`() = runTest {
        start(engines = TranslationEngines(listOf(OnDeviceEngine())), hasKey = false)

        worker().doWork()

        assertEquals(1, queuedPasses())
    }

    @Test
    fun `a build without the on-device engine still waits for the chat model key`() = runTest {
        start(engines = TranslationEngines(emptyList()), hasKey = false)

        worker().doWork()

        assertEquals(0, queuedPasses())
    }

    @Test
    fun `the manual engine queues nothing`() = runTest {
        appPreferences.articleEngine.set(TranslationEngineOption.MANUAL)
        start(engines = TranslationEngines(listOf(OnDeviceEngine())), hasKey = false)

        worker().doWork()

        assertEquals(0, queuedPasses())
    }

    @Test
    fun `the refresh queues the headline pass with the on-device engine and no key`() = runTest {
        start(engines = TranslationEngines(listOf(OnDeviceEngine())), hasKey = false)

        worker().doWork()

        assertEquals(1, queuedTitlePasses())
    }

    @Test
    fun `on open the refresh queues the headline pass too`() = runTest {
        appPreferences.translationTrigger.set(TranslationTrigger.ON_OPEN)
        start(engines = TranslationEngines(listOf(OnDeviceEngine())), hasKey = false)

        worker().doWork()

        assertEquals(1, queuedTitlePasses())
    }

    @Test
    fun `the never answer queues no headline pass`() = runTest {
        appPreferences.translationTrigger.set(TranslationTrigger.NEVER)
        start(engines = TranslationEngines(listOf(OnDeviceEngine())), hasKey = false)

        worker().doWork()

        assertEquals(0, queuedTitlePasses())
    }

    private fun start(engines: TranslationEngines, hasKey: Boolean) {
        stopKoin()
        startKoin {
            modules(
                module {
                    single { appPreferences }
                    single { engines }
                    // The headline pass the refresh queues runs at once in the test WorkManager;
                    // it needs its own account and detector, or its failure leaks into later tests.
                    single { mockk<com.jocmp.capy.Account>(relaxed = true) }
                    single { mockk<com.capyreader.app.translation.LanguageDetector>(relaxed = true) }
                    single<AiKeyStorage> { FakeKeyStorage(hasKey) }
                    single { mockk<FeedRefresher>(relaxed = true) }
                    // P7: the refresh asks the one rule every path asks; here it queues the real
                    // worker, so the assertions below are about what the app really enqueues.
                    single {
                        TitleTranslationQueue(
                            appPreferences = appPreferences,
                            engines = engines,
                            aiKeyStore = FakeKeyStorage(hasKey),
                            isOnWifi = { true },
                            enqueue = { TitleTranslationWorker.enqueue(context) },
                        )
                    }
                }
            )
        }
    }

    private fun worker(): RefreshFeedsWorker = TestListenableWorkerBuilder<RefreshFeedsWorker>(
        context = context as Application
    ).build()

    private fun queuedPasses(): Int {
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(BackgroundTranslationWorker.WORK_NAME)
            .get()

        assertTrue(infos.all { it.state != WorkInfo.State.FAILED })

        return infos.count { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
    }

    private fun queuedTitlePasses(): Int {
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(TitleTranslationWorker.WORK_NAME)
            .get()

        // The test WorkManager runs the work at once, so a pass is already finished here.
        assertTrue(infos.all { it.state != WorkInfo.State.FAILED })

        return infos.count {
            it.state == WorkInfo.State.SUCCEEDED ||
                it.state == WorkInfo.State.ENQUEUED ||
                it.state == WorkInfo.State.RUNNING
        }
    }

    private class OnDeviceEngine : TranslationEngine {
        override val engineTag: String = TranslationEngineOption.MLKIT.id

        override suspend fun translate(request: TranslationRequest): TranslationResult {
            return TranslationResult(
                html = request.html,
                title = request.title,
                translated = 0,
                total = 0,
            )
        }
    }

    private class FakeKeyStorage(private val key: Boolean) : AiKeyStorage {
        override val hasKey: Boolean
            get() = key

        override fun save(key: String) = Unit

        override fun read(): String? = null

        override fun delete() = Unit

        override fun masked(): String? = null
    }
}
