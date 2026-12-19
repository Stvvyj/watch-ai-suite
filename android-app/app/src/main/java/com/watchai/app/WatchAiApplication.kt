package com.watchai.app

import android.app.Application
import com.watchai.app.data.SettingsStore

class WatchAiApplication : Application() {
    lateinit var settingsStore: SettingsStore
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
    }
}
