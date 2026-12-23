package com.bifiler.files

import android.app.Application
import com.bifiler.files.util.CrashHandler
import com.bifiler.files.util.Prefs

class BifilerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        CrashHandler.install(this)
    }
}
