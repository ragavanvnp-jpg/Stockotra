package com.example

import android.app.Application
import com.example.core.diagnostics.StartupSyncStage
import com.example.core.diagnostics.StockoraDiagnostics

/**
 * Early process entry point so uncaught startup exceptions, WorkManager crashes,
 * and stage timelines are captured before any Activity or Worker executes.
 */
class StockoraApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        runCatching {
            StockoraDiagnostics.init(this)
            StockoraDiagnostics.recordStage(
                StartupSyncStage.BOOTING,
                "Application process initialized"
            )
        }
    }
}
