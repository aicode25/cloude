package com.max.builder.app

import android.app.Application
import com.max.builder.app.data.SecureTokenStore
import com.max.builder.app.runner.BuildTracker

class MaxApkBuilderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Restores the last build (phase, progress, log, APK) from disk so the screen survives app restarts.
        BuildTracker.init(this)
        // The encrypted token store needs the Android Keystore, which can take a while on some phones.
        // Warm it up in the background so the home screen never waits for it (online or offline).
        SecureTokenStore.warmUp(this)
    }
}
