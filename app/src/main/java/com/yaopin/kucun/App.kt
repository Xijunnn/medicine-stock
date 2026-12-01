package com.yaopin.kucun

import android.app.Application
import com.yaopin.kucun.data.Repository
import com.yaopin.kucun.notify.ExpiryWorker

class App : Application() {
    lateinit var repo: Repository
        private set
    lateinit var prefs: Prefs
        private set

    override fun onCreate() {
        super.onCreate()
        repo = Repository(this)
        prefs = Prefs(this)
        ExpiryWorker.ensureChannel(this)
        ExpiryWorker.schedule(this)
    }
}
