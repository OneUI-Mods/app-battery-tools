package net.ryuya_dev.appbatterytools

import android.app.Application

class ModuleApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ConfigurationAccess.grant(this)
        FrameworkServiceConnection.register(this)
    }
}
