package dev.roketnas

import android.app.Application

/** Turns on the debug checks ([Checks]) before anything else runs; brings Default up to date. */
class RoketnasApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Checks.install(this)
        Thread({ runCatching { Profiles.migrate(this) } }, "migrate").start()
    }
}
