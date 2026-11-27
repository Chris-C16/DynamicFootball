package com.livematch.island

import android.app.Application
import android.os.Build
import com.livematch.island.engine.MatchStateRepository

class LiveMatchApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val processName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                getProcessName()
            } catch (_: Throwable) {
                ""
            }
        } else {
            ""
        }
        if (!processName.endsWith(":crash")) {
            try {
                AppPreferences.init(this)
                MatchStateRepository.init(this)
            } catch (_: Throwable) {
            }
        }
    }
}
