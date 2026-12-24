package com.capyreader.app

import android.content.Context
import android.os.Bundle
import android.os.StrictMode
import android.os.StrictMode.setThreadPolicy
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import com.capyreader.app.common.AppLanguage
import com.capyreader.app.ui.EdgeToEdgeHelper.isEdgeToEdgeAvailable

abstract class BaseActivity: ComponentActivity() {
    /**
     * 0.5.55: the language picked in Settings -> Language is applied here, before the activity's
     * resources are read. With no pick the context is left as it is and the system decides.
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableStrictModeOnDebug()

        if (isEdgeToEdgeAvailable()) {
            enableEdgeToEdge()
        }
    }
}

private fun enableStrictModeOnDebug() {
    if (BuildConfig.DEBUG) {
        setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectNetwork()
                .penaltyDeath()
                .build()
        )
    }
}
