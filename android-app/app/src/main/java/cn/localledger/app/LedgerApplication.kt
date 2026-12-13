package cn.localledger.app

import android.app.Application

/** Installs global application lifecycle protections such as AppLock. */
class LedgerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLock.install(this)
    }
}
