package com.jrybicki.bmwsstexhaust

import android.app.Application
import com.jrybicki.bmwsstexhaust.ble.TransmitterRepository
import com.jrybicki.bmwsstexhaust.prefs.AppSettings

class ExhaustApp : Application() {

    lateinit var settings: AppSettings
        private set

    lateinit var repository: TransmitterRepository
        private set

    override fun onCreate() {
        super.onCreate()
        settings = AppSettings(this)
        repository = TransmitterRepository(this, settings)
    }
}
