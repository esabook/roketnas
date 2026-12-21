package dev.roketnas

import android.app.Application

/** Only to turn on the debug checks ([Checks]) before anything else runs. */
class RoketnasApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Checks.install(this)
    }
}
